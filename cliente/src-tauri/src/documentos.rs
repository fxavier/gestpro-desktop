//! Ficheiros recebidos do servidor. Os PDF ficam só pelo tempo de os ver: têm dados de clientes, e a pasta esvazia-se em
//! cada arranque.

use std::fs::{self, File};
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU32, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

use serde_json::json;

use crate::ligacao::{Documento, Falha, Resposta, Servidor};

pub struct Documentos {
    pasta: PathBuf,
    contador: AtomicU32,
}

impl Documentos {
    pub fn abrir(cache: &Path) -> Self {
        let pasta = cache.join("documentos");
        // Um PDF ainda aberto no Windows não se apaga: fica para o arranque seguinte.
        if let Ok(antigos) = fs::read_dir(&pasta) {
            for antigo in antigos.flatten() {
                let _ = fs::remove_file(antigo.path());
            }
        }
        Self {
            pasta,
            contador: AtomicU32::new(0),
        }
    }

    pub fn gravar(&self, pdf: &[u8]) -> io::Result<PathBuf> {
        fs::create_dir_all(&self.pasta)?;
        let instante = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap_or_default()
            .as_nanos();
        let n = self.contador.fetch_add(1, Ordering::Relaxed);
        let ficheiro = self
            .pasta
            .join(format!("{}-{instante}-{n}.pdf", std::process::id()));
        fs::write(&ficheiro, pdf)?;
        Ok(ficheiro)
    }
}

/// O pacote para o suporte, sem dados pessoais: fica nas Transferências, onde o utilizador o encontra para o enviar.
/// Nunca substitui um ficheiro que lá esteja.
pub async fn guardar_diagnostico(
    servidor: &Servidor,
    pasta: Option<PathBuf>,
    testemunho: String,
) -> Result<Resposta, Falha> {
    let zip = match servidor
        .pedir_ficheiro("/diagnostico".to_owned(), testemunho, "application/zip")
        .await?
    {
        Documento::Ficheiro(zip) => zip,
        Documento::Recusado(resposta) => return Ok(resposta),
    };
    let segundos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_secs();
    let ficheiro = pasta
        .ok_or(Falha::DocumentoNaoGuardado)?
        .join(format!("gestpro-diagnostico-{segundos}.zip"));
    gravar_novo(&ficheiro, &zip).map_err(|_| Falha::DocumentoNaoGuardado)?;
    Ok(Resposta {
        estado: 200,
        corpo: json!({ "ficheiro": ficheiro.to_string_lossy() }),
    })
}

/// Só um ficheiro novo, e inteiro: uma escrita que falhe apaga o que criou.
fn gravar_novo(ficheiro: &Path, conteudo: &[u8]) -> io::Result<()> {
    let mut novo = File::create_new(ficheiro)?;
    let escrito = novo.write_all(conteudo).and_then(|()| novo.sync_all());
    if escrito.is_err() {
        drop(novo);
        let _ = fs::remove_file(ficheiro);
    }
    escrito
}
