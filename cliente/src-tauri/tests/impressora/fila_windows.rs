//! O spooler verdadeiro do Windows.

use std::fs;
use std::process::Command;
use std::time::{Duration, Instant};

use gestpro_cliente::impressora::{Entrega, Estado, Falha};
use serde_json::{Value, json};

use crate::{Pasta, ambiente, base64, com, um_megabyte};

const FILA: &str = "GestPro prova ção";

fn chamada(nome: &str) -> Value {
    json!({ "tipo": "FILA", "nome": nome })
}

#[test]
fn uma_fila_que_nao_existe_e_inacessivel() {
    let impressoras = com(
        &Pasta::nova(),
        chamada("GestPro fila que não existe"),
        ambiente(),
    );
    assert_eq!(
        impressoras.imprimir("QQ=="),
        Err(Falha::ImpressoraInacessivel)
    );
    assert_eq!(impressoras.estado(), Ok(Estado::Inacessivel));
}

fn powershell(comando: &str) {
    let saida = Command::new("powershell")
        .args(["-NoProfile", "-NonInteractive", "-Command"])
        .arg(format!("$ErrorActionPreference = 'Stop'; {comando}"))
        .output()
        .expect("powershell");
    assert!(
        saida.status.success(),
        "{}",
        String::from_utf8_lossy(&saida.stderr)
    );
}

struct FilaDeProva(String);

impl Drop for FilaDeProva {
    fn drop(&mut self) {
        let _ = Command::new("powershell")
            .args(["-NoProfile", "-NonInteractive", "-Command"])
            .arg(format!(
                "Remove-Printer -Name '{FILA}'; Start-Sleep 1; Remove-PrinterPort -Name '{}'",
                self.0
            ))
            .output();
    }
}

/// Cria uma fila cuja porta é um ficheiro. Só no CI: não se mexe nas impressoras de ninguém.
#[test]
fn uma_fila_verdadeira_recebe_os_mesmos_octetos() {
    if std::env::var_os("GITHUB_ACTIONS").is_none() {
        eprintln!("não correu: só cria a fila de prova no CI");
        return;
    }
    let pasta = Pasta::nova();
    let ficheiro = pasta.0.join("saida.prn");
    let porta = ficheiro.display().to_string();
    powershell(&format!(
        "Start-Service Spooler; Add-PrinterDriver -Name 'Generic / Text Only'; \
         Add-PrinterPort -Name '{porta}'; \
         Add-Printer -Name '{FILA}' -DriverName 'Generic / Text Only' -PortName '{porta}'"
    ));
    let _fila = FilaDeProva(porta);

    let impressoras = com(&pasta, chamada(FILA), ambiente());
    let filas = impressoras.listar();
    assert!(filas.iter().any(|f| f == FILA), "{filas:?}");
    assert_eq!(impressoras.estado(), Ok(Estado::Desconhecido));
    assert_eq!(
        impressoras.imprimir(&base64(&um_megabyte())),
        Ok(Entrega::SemConfirmacao)
    );
    let prazo = Instant::now() + Duration::from_secs(60);
    let mut impresso = Vec::new();
    while impresso.len() < 1_000_000 && Instant::now() < prazo {
        std::thread::sleep(Duration::from_millis(200));
        impresso = fs::read(&ficheiro).unwrap_or_default();
    }
    assert!(impresso == um_megabyte(), "{} octetos", impresso.len());
}
