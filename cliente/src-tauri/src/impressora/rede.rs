//! Impressora de rede: ESC/POS por TCP, normalmente na porta 9100.

use std::io::{self, ErrorKind, Read, Write};
use std::net::{TcpStream, ToSocketAddrs};
use std::time::{Duration, Instant};

use super::{Ambiente, Entrega, Estado, Falha};

/// `GS r 1`: só é executado depois de tudo o que veio antes, e não o é sem papel.
const CONFIRMAR: &[u8] = b"\x1dr\x01";
/// Aos poucos, para o tempo de espera valer por cada bloco e não pelo trabalho inteiro.
const BLOCO: usize = 4096;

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
    if enviar(&mut fio, octetos).is_err() {
        return Ok(Entrega::SemConfirmacao);
    }
    // A resposta tem os bits 4 e 7 a zero. Uma resposta atrasada a `DLE EOT` tem o 4 a um.
    match ler(&mut fio, ambiente.confirmacao, |o| o & 0x90 == 0) {
        Leitura::Octeto(_) => Ok(Entrega::Impressa),
        Leitura::Silencio | Leitura::Cortada => Ok(Entrega::SemConfirmacao),
    }
}

fn ligar(endereco: &str, porta: u16, ambiente: &Ambiente) -> io::Result<TcpStream> {
    let mut erro = ErrorKind::NotFound.into();
    for morada in (endereco, porta).to_socket_addrs()? {
        match TcpStream::connect_timeout(&morada, ambiente.ligar) {
            Ok(fio) => {
                fio.set_nodelay(true)?;
                fio.set_write_timeout(Some(ambiente.confirmacao))?;
                return Ok(fio);
            }
            Err(falhou) => erro = falhou,
        }
    }
    Err(erro)
}

/// `DLE EOT` 2 (tampa e avarias) e 4 (papel). A tampa primeiro: aberta, o papel também parece faltar.
fn perguntar_estado(fio: &mut TcpStream, limite: Duration) -> Estado {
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

fn perguntar(fio: &mut TcpStream, n: u8, limite: Duration) -> Leitura {
    if fio.write_all(&[0x10, 0x04, n]).is_err() {
        return Leitura::Cortada;
    }
    // Os bits fixos de qualquer resposta a `DLE EOT`.
    ler(fio, limite, |o| o & 0x93 == 0x12)
}

fn enviar(fio: &mut TcpStream, octetos: &[u8]) -> io::Result<()> {
    for bloco in octetos.chunks(BLOCO) {
        fio.write_all(bloco)?;
    }
    fio.write_all(CONFIRMAR)
}

/// O primeiro octeto que serve, dentro do tempo; os outros ignoram-se.
fn ler(fio: &mut TcpStream, limite: Duration, serve: fn(u8) -> bool) -> Leitura {
    let prazo = Instant::now() + limite;
    loop {
        let resta = prazo.saturating_duration_since(Instant::now());
        if resta.is_zero() {
            return Leitura::Silencio;
        }
        let mut octeto = [0];
        match fio
            .set_read_timeout(Some(resta))
            .and_then(|()| fio.read(&mut octeto))
        {
            Ok(0) => return Leitura::Cortada,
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
