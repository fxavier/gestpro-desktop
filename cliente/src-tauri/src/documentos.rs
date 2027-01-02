//! Ficheiros recebidos do servidor. Os PDF ficam só pelo tempo de os ver: têm dados de clientes, e a pasta esvazia-se em
//! cada arranque.

use std::fs::{self, File, OpenOptions};
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU32, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

use serde_json::json;

use crate::ligacao::{Falha, Resposta, Servidor};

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

/// O pacote para o suporte, sem dados pessoais.
pub async fn guardar_diagnostico(
    servidor: &Servidor,
    pasta: Option<PathBuf>,
    testemunho: String,
) -> Result<Resposta, Falha> {
    let zip = ("application/zip", "zip");
    let caminho = "/diagnostico".to_owned();
    guardar(servidor, pasta, testemunho, caminho, zip, "diagnostico").await
}

/// Todos os dados da empresa. Pode ser maior do que a memória.
pub async fn guardar_exportacao(
    servidor: &Servidor,
    pasta: Option<PathBuf>,
    testemunho: String,
) -> Result<Resposta, Falha> {
    let zip = ("application/zip", "zip");
    let caminho = "/exportacao".to_owned();
    guardar(servidor, pasta, testemunho, caminho, zip, "exportacao").await
}

/// O CSV de um mês, `AAAA-MM`, para o contabilista. O nome do ficheiro diz que não é o da AT.
pub async fn guardar_documentos_do_mes(
    servidor: &Servidor,
    pasta: Option<PathBuf>,
    testemunho: String,
    mes: String,
) -> Result<Resposta, Falha> {
    if !e_um_mes(&mes) {
        return Err(Falha::PedidoRecusado);
    }
    let caminho = format!("/faturacao/documentos-do-mes/csv?mes={mes}");
    let nome = format!("documentos-{mes}-nao-oficial");
    guardar(
        servidor,
        pasta,
        testemunho,
        caminho,
        ("text/csv", "csv"),
        &nome,
    )
    .await
}

/// O mapa do IVA apurado de um mês, `AAAA-MM`, tal como ficou gravado.
pub async fn guardar_mapa_do_iva(
    servidor: &Servidor,
    pasta: Option<PathBuf>,
    testemunho: String,
    mes: String,
) -> Result<Resposta, Falha> {
    if !e_um_mes(&mes) {
        return Err(Falha::PedidoRecusado);
    }
    let caminho = format!("/contabilidade/periodos/{mes}/iva/mapa");
    let nome = format!("iva-{mes}");
    let csv = ("text/csv", "csv");
    guardar(servidor, pasta, testemunho, caminho, csv, &nome).await
}

/// Vai no caminho do pedido e no nome do ficheiro.
fn e_um_mes(mes: &str) -> bool {
    mes.len() == 7
        && mes.bytes().enumerate().all(|(i, b)| match i {
            4 => b == b'-',
            _ => b.is_ascii_digit(),
        })
}

/// Grava nas Transferências, onde o utilizador o encontra, à medida que chega. Só tem o nome final depois de inteiro, e
/// nunca substitui um que lá esteja.
async fn guardar(
    servidor: &Servidor,
    pasta: Option<PathBuf>,
    testemunho: String,
    caminho: String,
    (tipo, extensao): (&str, &str),
    nome: &str,
) -> Result<Resposta, Falha> {
    let segundos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_secs();
    let ficheiro = pasta.map(|p| p.join(format!("gestpro-{nome}-{segundos}.{extensao}")));
    let mut parte: Option<Parte> = None;
    let recusa = servidor
        .descarregar(caminho, testemunho, tipo, |bloco| {
            if parte.is_none() {
                let ficheiro = ficheiro.as_deref().ok_or(Falha::DocumentoNaoGuardado)?;
                parte = Some(Parte::nova(ficheiro).map_err(|_| Falha::DocumentoNaoGuardado)?);
            }
            match &mut parte {
                Some(p) => p.escrever(bloco).map_err(|_| Falha::DocumentoNaoGuardado),
                None => Ok(()),
            }
        })
        .await?;
    if let Some(recusa) = recusa {
        return Ok(recusa);
    }
    let gravado = parte
        .ok_or(Falha::DocumentoNaoGuardado)?
        .acabar()
        .map_err(|_| Falha::DocumentoNaoGuardado)?;
    Ok(Resposta {
        estado: 200,
        corpo: json!({ "ficheiro": gravado.to_string_lossy() }),
    })
}

/// Um ficheiro a meio, com `.parte` no fim do nome. Apaga-se se não chegar a acabar.
struct Parte {
    destino: PathBuf,
    provisorio: PathBuf,
    escrita: Option<File>,
}

impl Parte {
    fn nova(destino: &Path) -> io::Result<Self> {
        if destino.exists() {
            return Err(io::ErrorKind::AlreadyExists.into());
        }
        let mut provisorio = destino.as_os_str().to_owned();
        provisorio.push(".parte");
        let provisorio = PathBuf::from(provisorio);
        let mut opcoes = OpenOptions::new();
        opcoes.write(true).create_new(true);
        // Pode levar dados pessoais. Em Windows as Transferências já só as lê a conta do utilizador.
        #[cfg(unix)]
        std::os::unix::fs::OpenOptionsExt::mode(&mut opcoes, 0o600);
        let escrita = Some(opcoes.open(&provisorio)?);
        Ok(Self {
            destino: destino.to_owned(),
            provisorio,
            escrita,
        })
    }

    fn escrever(&mut self, bloco: &[u8]) -> io::Result<()> {
        self.escrita.as_mut().map_or(Ok(()), |f| f.write_all(bloco))
    }

    fn acabar(mut self) -> io::Result<PathBuf> {
        if let Some(escrita) = self.escrita.take() {
            escrita.sync_all()?;
        }
        fs::rename(&self.provisorio, &self.destino)?;
        Ok(self.destino.clone())
    }
}

impl Drop for Parte {
    fn drop(&mut self) {
        // Em Windows não se apaga um ficheiro aberto. Depois de acabar já não existe com este nome.
        self.escrita = None;
        let _ = fs::remove_file(&self.provisorio);
    }
}
