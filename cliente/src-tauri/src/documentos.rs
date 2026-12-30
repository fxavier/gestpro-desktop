//! PDF recebidos do servidor, só pelo tempo de os ver. Têm dados de clientes: esvazia-se a pasta em cada arranque.

use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU32, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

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
