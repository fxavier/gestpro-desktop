//! Impressora de rede: ESC/POS por TCP, normalmente na porta 9100.

use std::io::{self, ErrorKind, Read, Write};
use std::net::{TcpStream, ToSocketAddrs};
use std::time::{Duration, Instant};

use super::{Ambiente, Entrega, Estado, Falha};

/// `GS r 1`: só é executado depois de tudo o que veio antes, e não o é sem papel.
const CONFIRMAR: &[u8] = b"\x1dr\x01";
/// Aos poucos, para o tempo de espera valer por cada bloco e não pelo trabalho inteiro.
const BLOCO: usize = 4096;

struct Fio {
    tcp: TcpStream,
    /// O que ainda falta deitar fora de um aviso automático. Fica aqui porque ele pode chegar partido.
    por_saltar: u8,
}

enum Leitura {
    Octeto(u8),
    Silencio,
    Cortada,
}

pub fn estado(endereco: &str, porta: u16, ambiente: &Ambiente) -> Estado {
    match ligar(endereco, porta, ambiente) {
        Ok(mut fio) => perguntar_estado(&mut fio, ambiente.estado),
        Err(_) => Estado::Inacessivel,
    }
}

pub fn imprimir(
    endereco: &str,
    porta: u16,
    octetos: &[u8],
    ambiente: &Ambiente,
) -> Result<Entrega, Falha> {
    let mut fio = ligar(endereco, porta, ambiente).map_err(|_| Falha::ImpressoraInacessivel)?;
    match perguntar_estado(&mut fio, ambiente.estado) {
        Estado::Inacessivel => return Err(Falha::ImpressoraInacessivel),
        Estado::SemPapel => return Err(Falha::SemPapel),
        Estado::TampaAberta => return Err(Falha::TampaAberta),
        Estado::Pronta | Estado::Desconhecido => {}
    }
    // Daqui em diante nunca é uma falha limpa. O sistema pode dar erro numa escrita de que já saiu parte.
    if enviar(&mut fio, octetos, ambiente.trabalho).is_err() {
        return Ok(Entrega::SemConfirmacao);
    }
    // A resposta tem os bits 4 e 7 a zero. Uma resposta atrasada a `DLE EOT` tem o 4 a um.
    match ler(&mut fio, ambiente.confirmacao, |o| o & 0x90 == 0) {
        Leitura::Octeto(papel) if papel & 0x0C == 0 => Ok(Entrega::Impressa),
        // Também quando responde que ficou sem papel: não se sabe até onde imprimiu.
        _ => Ok(Entrega::SemConfirmacao),
    }
}

fn ligar(endereco: &str, porta: u16, ambiente: &Ambiente) -> io::Result<Fio> {
    let mut erro = ErrorKind::NotFound.into();
    for morada in (endereco, porta).to_socket_addrs()? {
        match TcpStream::connect_timeout(&morada, ambiente.ligar) {
            Ok(tcp) => {
                tcp.set_nodelay(true)?;
                tcp.set_write_timeout(Some(ambiente.confirmacao))?;
                return Ok(Fio { tcp, por_saltar: 0 });
            }
            Err(falhou) => erro = falhou,
        }
    }
    Err(erro)
}

/// `DLE EOT` 2 (tampa e avarias) e 4 (papel). A tampa primeiro: aberta, o papel também parece faltar.
fn perguntar_estado(fio: &mut Fio, limite: Duration) -> Estado {
    let avaria = match perguntar(fio, 2, limite) {
        Leitura::Octeto(avaria) => avaria,
        Leitura::Silencio => return Estado::Desconhecido,
        Leitura::Cortada => return Estado::Inacessivel,
    };
    if avaria & 0x04 != 0 {
        return Estado::TampaAberta;
    }
    if avaria & 0x20 != 0 {
        return Estado::SemPapel;
    }
    match perguntar(fio, 4, limite) {
        Leitura::Octeto(papel) if papel & 0x60 != 0 => Estado::SemPapel,
        Leitura::Cortada => Estado::Inacessivel,
        // Outra avaria, como a guilhotina presa, que o contrato não distingue.
        _ if avaria & 0x40 != 0 => Estado::Desconhecido,
        _ => Estado::Pronta,
    }
}

fn perguntar(fio: &mut Fio, n: u8, limite: Duration) -> Leitura {
    if fio.tcp.write_all(&[0x10, 0x04, n]).is_err() {
        return Leitura::Cortada;
    }
    // Os bits fixos de qualquer resposta a `DLE EOT`.
    ler(fio, limite, |o| o & 0x93 == 0x12)
}

fn enviar(fio: &mut Fio, octetos: &[u8], limite: Duration) -> io::Result<()> {
    let prazo = Instant::now() + limite;
    for bloco in octetos.chunks(BLOCO) {
        if Instant::now() > prazo {
            return Err(ErrorKind::TimedOut.into());
        }
        fio.tcp.write_all(bloco)?;
    }
    fio.tcp.write_all(CONFIRMAR)
}

/// O primeiro octeto que serve, dentro do tempo; os outros ignoram-se. Se alguém ligou o aviso automático (`GS a`),
/// chegam a qualquer altura grupos de quatro octetos: o primeiro reconhece-se e os três seguintes parecem respostas.
fn ler(fio: &mut Fio, limite: Duration, serve: fn(u8) -> bool) -> Leitura {
    let prazo = Instant::now() + limite;
    loop {
        let resta = prazo.saturating_duration_since(Instant::now());
        if resta.is_zero() {
            return Leitura::Silencio;
        }
        let mut octeto = [0];
        match fio
            .tcp
            .set_read_timeout(Some(resta))
            .and_then(|()| fio.tcp.read(&mut octeto))
        {
            Ok(0) => return Leitura::Cortada,
            Ok(_) if fio.por_saltar > 0 => fio.por_saltar -= 1,
            Ok(_) if octeto[0] & 0x93 == 0x10 => fio.por_saltar = 3,
            Ok(_) if serve(octeto[0]) => return Leitura::Octeto(octeto[0]),
            Ok(_) => {}
            Err(erro)
                if matches!(
                    erro.kind(),
                    ErrorKind::WouldBlock | ErrorKind::TimedOut | ErrorKind::Interrupted
                ) => {}
            Err(_) => return Leitura::Cortada,
        }
    }
}
