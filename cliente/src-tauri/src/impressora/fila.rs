//! Fila do sistema: o `lp` do CUPS em Ubuntu e macOS, o spooler em Windows.
//! A fila só diz que aceitou, por isso o melhor resultado é `SemConfirmacao`.

#[cfg(unix)]
pub use cups::{imprimir, listar};
#[cfg(windows)]
pub use spooler::{imprimir, listar};

#[cfg(unix)]
mod cups {
    use std::io::Write;
    use std::process::{Command, Stdio};
    use std::thread;
    use std::time::{Duration, Instant};

    use crate::impressora::{Ambiente, Entrega, Falha};

    /// Vazia se o CUPS não responder.
    pub fn listar(ambiente: &Ambiente) -> Vec<String> {
        let saida = Command::new(ambiente.programas.join("lpstat"))
            .arg("-e")
            .stdin(Stdio::null())
            .output()
            .map(|s| s.stdout)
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
        let prazo = Instant::now() + ambiente.fila;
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
    use crate::impressora::{Ambiente, Entrega, Falha};

    pub fn listar(_: &Ambiente) -> Vec<String> {
        gestpro_spooler::listar()
    }

    pub fn imprimir(nome: &str, octetos: Vec<u8>, _: &Ambiente) -> Result<Entrega, Falha> {
        match gestpro_spooler::imprimir(nome, &octetos) {
            Err(gestpro_spooler::Falha::NadaEnviado) => Err(Falha::ImpressoraInacessivel),
            Ok(()) | Err(gestpro_spooler::Falha::Interrompido) => Ok(Entrega::SemConfirmacao),
        }
    }
}
