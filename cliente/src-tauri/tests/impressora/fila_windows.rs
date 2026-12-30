//! O spooler verdadeiro do Windows.

use std::io::Read;
use std::net::TcpListener;
use std::process::Command;
use std::sync::mpsc::channel;
use std::thread;
use std::time::Duration;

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

fn powershell(comando: &str) -> String {
    let saida = Command::new("powershell")
        .args(["-NoProfile", "-NonInteractive", "-Command"])
        .arg(format!("$ErrorActionPreference = 'Stop'; {comando}"))
        .output()
        .expect("powershell");
    let escrito = [saida.stdout, saida.stderr].concat();
    let escrito = String::from_utf8_lossy(&escrito).into_owned();
    assert!(saida.status.success(), "{escrito}");
    escrito
}

struct FilaDeProva;

impl Drop for FilaDeProva {
    fn drop(&mut self) {
        let _ = Command::new("powershell")
            .args(["-NoProfile", "-NonInteractive", "-Command"])
            .arg(format!(
                "Remove-Printer -Name '{FILA}'; Start-Sleep 1; Remove-PrinterPort -Name '{FILA}'"
            ))
            .output();
    }
}

/// Cria uma fila `RAW` que acaba numa porta TCP deste teste, como numa impressora de rede.
/// Só no CI: não se mexe nas impressoras de ninguém.
#[test]
fn uma_fila_verdadeira_recebe_os_mesmos_octetos() {
    if std::env::var_os("GITHUB_ACTIONS").is_none() {
        eprintln!("não correu: só cria a fila de prova no CI");
        return;
    }
    let escuta = TcpListener::bind("127.0.0.1:0").expect("porta livre");
    let porta = escuta.local_addr().expect("morada").port();
    let (envia, trabalhos) = channel();
    thread::spawn(move || {
        for mut fio in escuta.incoming().flatten() {
            let mut recebido = Vec::new();
            let _ = fio.read_to_end(&mut recebido);
            // O spooler pode ligar só para ver se está alguém.
            if !recebido.is_empty() {
                let _ = envia.send(recebido);
            }
        }
    });
    powershell(&format!(
        "Start-Service Spooler; Add-PrinterDriver -Name 'Generic / Text Only'; \
         Add-PrinterPort -Name '{FILA}' -PrinterHostAddress 127.0.0.1 -PortNumber {porta}; \
         Add-Printer -Name '{FILA}' -DriverName 'Generic / Text Only' -PortName '{FILA}'"
    ));
    let _fila = FilaDeProva;

    let impressoras = com(&Pasta::nova(), chamada(FILA), ambiente());
    let filas = impressoras.listar();
    assert!(filas.iter().any(|f| f == FILA), "{filas:?}");
    assert_eq!(impressoras.estado(), Ok(Estado::Desconhecido));
    assert_eq!(
        impressoras.imprimir(&base64(&um_megabyte())),
        Ok(Entrega::SemConfirmacao)
    );
    let impresso = trabalhos
        .recv_timeout(Duration::from_secs(60))
        .unwrap_or_else(|_| {
            panic!(
                "nada saiu da fila: {}",
                powershell(&format!(
                    "Get-Printer -Name '{FILA}' | Format-List; Get-PrintJob -PrinterName '{FILA}' | Format-List"
                ))
            )
        });
    assert!(impresso == um_megabyte(), "{} octetos", impresso.len());
}
