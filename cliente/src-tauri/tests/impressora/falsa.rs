//! Impressora falsa em 127.0.0.1. Cada teste diz o que ela faz com cada ligação.

use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::Arc;
use std::sync::mpsc::{Receiver, Sender, channel};
use std::thread;
use std::time::Duration;

pub const SEM_AVARIA: u8 = 0x12;
/// Resposta a `GS r 1`: os bits dos sensores a zero, há papel.
pub const COM_PAPEL: u8 = 0x00;

const FIM: &[u8] = b"\x1dr\x01";

pub struct Falsa {
    pub porta: u16,
    trabalhos: Receiver<Vec<u8>>,
}

pub struct Fio {
    tcp: TcpStream,
    trabalhos: Sender<Vec<u8>>,
}

impl Falsa {
    /// Aceita várias ligações ao mesmo tempo, ao contrário de muitas impressoras: assim vê-se se se atropelam.
    pub fn nova(comportamento: impl Fn(&mut Fio) + Send + Sync + 'static) -> Self {
        let escuta = TcpListener::bind("127.0.0.1:0").expect("porta livre");
        let porta = escuta.local_addr().expect("morada").port();
        let (envia, trabalhos) = channel();
        let comportamento = Arc::new(comportamento);
        thread::spawn(move || {
            for tcp in escuta.incoming().flatten() {
                let comportamento = Arc::clone(&comportamento);
                let trabalhos = envia.clone();
                thread::spawn(move || comportamento(&mut Fio { tcp, trabalhos }));
            }
        });
        Self { porta, trabalhos }
    }

    /// Com papel, fechada e a confirmar no fim.
    pub fn boa() -> Self {
        Self::nova(|fio| {
            fio.estado(SEM_AVARIA, SEM_AVARIA);
            fio.trabalho();
            fio.diz(COM_PAPEL);
            fio.espera_o_fim();
        })
    }

    /// O trabalho recebido, sem os pedidos de estado.
    pub fn recebido(&self) -> Vec<u8> {
        self.trabalhos
            .recv_timeout(Duration::from_secs(10))
            .expect("a impressora não recebeu nenhum trabalho completo")
    }

    /// O que chegou depois do estado, numa ligação que o cliente devia ter fechado sem enviar nada.
    pub fn nada_recebido(&self) {
        assert_eq!(self.recebido(), b"", "chegaram octetos do trabalho");
    }
}

impl Fio {
    pub fn pergunta(&mut self, n: u8) {
        let mut pedido = [0; 3];
        self.tcp.read_exact(&mut pedido).expect("pedido de estado");
        assert_eq!(pedido, [0x10, 0x04, n]);
    }

    pub fn estado(&mut self, avaria: u8, papel: u8) {
        self.pergunta(2);
        self.diz(avaria);
        self.pergunta(4);
        self.diz(papel);
    }

    pub fn diz(&mut self, octeto: u8) {
        let _ = self.tcp.write_all(&[octeto]);
    }

    /// Lê até `GS r 1`, que tira, e guarda o resto para o teste.
    pub fn trabalho(&mut self) {
        let mut recebido = Vec::new();
        let mut bloco = [0; 8192];
        while !recebido.ends_with(FIM) {
            match self.tcp.read(&mut bloco) {
                Ok(n) if n > 0 => recebido.extend_from_slice(&bloco[..n]),
                _ => return,
            }
        }
        recebido.truncate(recebido.len() - FIM.len());
        let _ = self.trabalhos.send(recebido);
    }

    /// Guarda para o teste o que ainda chegar até o cliente fechar.
    pub fn espera_o_fim(&mut self) {
        let mut resto = Vec::new();
        let _ = self.tcp.read_to_end(&mut resto);
        let _ = self.trabalhos.send(resto);
    }

    pub fn le(&mut self, quantos: usize) {
        let mut lido = vec![0; quantos];
        self.tcp.read_exact(&mut lido).expect("octetos");
    }
}
