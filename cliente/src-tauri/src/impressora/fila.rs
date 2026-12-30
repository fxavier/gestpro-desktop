//! Fila do sistema: o `lp` do CUPS em Ubuntu e macOS, o spooler em Windows.
//! A fila só diz que aceitou, por isso o melhor resultado é `SemConfirmacao`.

use std::sync::mpsc;
use std::thread;
use std::time::Duration;

#[cfg(unix)]
pub use cups::{imprimir, listar};
#[cfg(windows)]
pub use spooler::{imprimir, listar};

/// Desiste ao fim do prazo. Quem não respondeu fica num fio à parte, porque o sistema não deixa interrompê-lo.
fn com_prazo<T: Send + 'static>(
    prazo: Duration,
    accao: impl FnOnce() -> T + Send + 'static,
) -> Option<T> {
    let (diz, ouve) = mpsc::channel();
    thread::spawn(move || diz.send(accao()));
    ouve.recv_timeout(prazo).ok()
}

#[cfg(unix)]
mod cups {
    use std::io::Write;
    use std::process::{Command, Stdio};
    use std::thread;
    use std::time::{Duration, Instant};

    use super::com_prazo;
    use crate::impressora::{Ambiente, Entrega, Falha};

    /// Vazia se o CUPS não responder.
    pub fn listar(ambiente: &Ambiente) -> Vec<String> {
        let mut lpstat = Command::new(ambiente.programas.join("lpstat"));
        lpstat.arg("-e").stdin(Stdio::null());
        let saida = com_prazo(ambiente.listagem, move || {
            lpstat.output().map(|s| s.stdout).unwrap_or_default()
        })
        .unwrap_or_default();
        String::from_utf8_lossy(&saida)
            .lines()
            .map(str::to_owned)
            .collect()
    }

    pub fn imprimir(nome: &str, octetos: Vec<u8>, ambiente: &Ambiente) -> Result<Entrega, Falha> {
        // O `lp` toma sempre o que vem a seguir a `-d` como nome, mesmo que comece por «-».
        // As saídas deitam-se fora: podiam levar o trabalho para os registos.
        let mut lp = Command::new(ambiente.programas.join("lp"))
            .args(["-d", nome, "-o", "raw"])
            .stdin(Stdio::piped())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn()
            .map_err(|_| Falha::ImpressoraInacessivel)?;
        if let Some(mut entrada) = lp.stdin.take() {
            // À parte, porque um `lp` parado não lê. Se ele fechar a entrada, é a saída dele que conta.
            thread::spawn(move || entrada.write_all(&octetos));
        }
        let prazo = Instant::now() + ambiente.trabalho;
        while Instant::now() < prazo {
            match lp.try_wait() {
                // Um `lp` que falha cancela o trabalho; se foi morto, não se sabe.
                Ok(Some(saida)) if !saida.success() && saida.code().is_some() => {
                    return Err(Falha::ImpressoraInacessivel);
                }
                Ok(None) => thread::sleep(Duration::from_millis(20)),
                _ => return Ok(Entrega::SemConfirmacao),
            }
        }
        let _ = lp.kill();
        let _ = lp.wait();
        Ok(Entrega::SemConfirmacao)
    }
}

#[cfg(windows)]
mod spooler {
    use super::com_prazo;
    use crate::impressora::{Ambiente, Entrega, Falha};

    pub fn listar(ambiente: &Ambiente) -> Vec<String> {
        com_prazo(ambiente.listagem, gestpro_spooler::listar).unwrap_or_default()
    }

    pub fn imprimir(nome: &str, octetos: Vec<u8>, ambiente: &Ambiente) -> Result<Entrega, Falha> {
        // Abrir um nome qualquer deixava a interface ligar este computador a outro, em `\\outro\fila`.
        let Some(nome) = listar(ambiente)
            .into_iter()
            .find(|f| f.eq_ignore_ascii_case(nome))
        else {
            return Err(Falha::ImpressoraInacessivel);
        };
        match com_prazo(ambiente.trabalho, move || {
            gestpro_spooler::imprimir(&nome, &octetos)
        }) {
            Some(Err(gestpro_spooler::Falha::NadaEnviado)) => Err(Falha::ImpressoraInacessivel),
            // Sem resposta a tempo, o trabalho ainda pode sair.
            Some(Ok(()) | Err(gestpro_spooler::Falha::Interrompido)) | None => {
                Ok(Entrega::SemConfirmacao)
            }
        }
    }
}
