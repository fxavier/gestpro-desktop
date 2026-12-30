//! Ligação ao servidor. Contrato em docs/contratos/ligacao-nativa.md.
//!
//! `Pedido` e `Resposta` não têm `Debug` de propósito: levam testemunhos e palavras-passe.

use std::fs::{self, File};
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard, PoisonError};
use std::time::Duration;

use reqwest::header::CONTENT_TYPE;
use reqwest::redirect::Policy;
use reqwest::{Client, Method};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use url::Url;

use crate::certificado::{Impressao, configurar_tls, e_do_certificado};

#[derive(Deserialize)]
pub struct Pedido {
    pub metodo: String,
    pub caminho: String,
    pub testemunho: Option<String>,
    pub corpo: Option<Value>,
}

#[derive(Serialize)]
pub struct Resposta {
    pub estado: u16,
    pub corpo: Value,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Ligacao {
    pub endereco: String,
    pub impressao_digital: String,
}

/// Serializa como `{ "codigo": "SEM_LIGACAO" }`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(tag = "codigo", rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Falha {
    SemLigacao,
    LigacaoInvalida,
    ServidorInacessivel,
    CertificadoInesperado,
    RespostaInvalida,
    PedidoRecusado,
    DocumentoNaoAberto,
    LigacaoNaoGuardada,
}

/// Um PDF, ou o que o servidor respondeu em vez dele.
pub enum Documento {
    Pdf(Vec<u8>),
    Recusado(Resposta),
}

struct Recebida {
    estado: u16,
    pdf: bool,
    bytes: Vec<u8>,
}

impl Recebida {
    fn json(self) -> Result<Resposta, Falha> {
        let corpo = if self.bytes.is_empty() {
            Value::Null
        } else {
            serde_json::from_slice(&self.bytes).map_err(|_| Falha::RespostaInvalida)?
        };
        Ok(Resposta {
            estado: self.estado,
            corpo,
        })
    }
}

#[derive(Clone, Copy)]
pub struct Limites {
    pub ligar: Duration,
    pub pedido: Duration,
    /// Em bytes.
    pub resposta: usize,
}

impl Limites {
    pub const CONTRATO: Self = Self {
        ligar: Duration::from_secs(5),
        pedido: Duration::from_secs(30),
        resposta: 10_000_000,
    };
}

/// A ligação em uso, já validada.
#[derive(Clone)]
struct Activa {
    ligacao: Ligacao,
    http: Client,
    limite_da_resposta: usize,
}

pub struct Servidor {
    ficheiro: PathBuf,
    limites: Limites,
    activa: Mutex<Option<Activa>>,
}

impl Servidor {
    /// Um ficheiro em falta, ilegível ou inválido vale como «ainda não se indicou o servidor»:
    /// o utilizador volta a indicar a impressão digital e nunca se confia sozinho em nenhuma.
    pub fn abrir(pasta: &Path, limites: Limites) -> Self {
        let ficheiro = pasta.join("ligacao.json");
        let activa = fs::read(&ficheiro)
            .ok()
            .and_then(|bytes| serde_json::from_slice(&bytes).ok())
            .and_then(|ligacao| Activa::nova(&ligacao, limites).ok());
        Self {
            ficheiro,
            limites,
            activa: Mutex::new(activa),
        }
    }

    pub fn obter(&self) -> Option<Ligacao> {
        self.activa().as_ref().map(|a| a.ligacao.clone())
    }

    pub async fn definir(&self, ligacao: Ligacao) -> Result<(), Falha> {
        let nova = Activa::nova(&ligacao, self.limites)?;
        // Qualquer estado serve, mesmo 503: o que se confirma é o certificado. O corpo tem de ser JSON ou vazio.
        nova.pedir(Pedido {
            metodo: "GET".to_owned(),
            caminho: "/saude".to_owned(),
            testemunho: None,
            corpo: None,
        })
        .await?;
        let mut activa = self.activa();
        self.guardar(&nova.ligacao)
            .map_err(|_| Falha::LigacaoNaoGuardada)?;
        *activa = Some(nova);
        Ok(())
    }

    pub async fn pedir(&self, pedido: Pedido) -> Result<Resposta, Falha> {
        let activa = self.activa().clone().ok_or(Falha::SemLigacao)?;
        activa.pedir(pedido).await
    }

    pub async fn pedir_pdf(&self, caminho: String, testemunho: String) -> Result<Documento, Falha> {
        let activa = self.activa().clone().ok_or(Falha::SemLigacao)?;
        let recebida = activa
            .receber(Pedido {
                metodo: "GET".to_owned(),
                caminho,
                testemunho: Some(testemunho),
                corpo: None,
            })
            .await?;
        match (recebida.estado, recebida.pdf) {
            (200, true) => Ok(Documento::Pdf(recebida.bytes)),
            (200, false) => Err(Falha::RespostaInvalida),
            _ => recebida.json().map(Documento::Recusado),
        }
    }

    /// Escreve ao lado e troca, para uma falha a meio nunca estragar a ligação anterior.
    fn guardar(&self, ligacao: &Ligacao) -> io::Result<()> {
        if let Some(pasta) = self.ficheiro.parent() {
            fs::create_dir_all(pasta)?;
        }
        let novo = self.ficheiro.with_extension("novo");
        let mut escrita = File::create(&novo)?;
        escrita.write_all(&serde_json::to_vec(ligacao)?)?;
        escrita.sync_all()?;
        drop(escrita);
        fs::rename(&novo, &self.ficheiro)
    }

    fn activa(&self) -> MutexGuard<'_, Option<Activa>> {
        self.activa.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

impl Activa {
    fn nova(ligacao: &Ligacao, limites: Limites) -> Result<Self, Falha> {
        let endereco = ler_origem(&ligacao.endereco).ok_or(Falha::LigacaoInvalida)?;
        let (impressao_digital, impressao) =
            ler_impressao(&ligacao.impressao_digital).ok_or(Falha::LigacaoInvalida)?;
        let http = Client::builder()
            .tls_backend_preconfigured(configurar_tls(impressao))
            .https_only(true)
            .no_proxy()
            .redirect(Policy::none())
            .connect_timeout(limites.ligar)
            .timeout(limites.pedido)
            .build()
            .expect("configuração HTTP fixa");
        Ok(Self {
            ligacao: Ligacao {
                endereco,
                impressao_digital,
            },
            http,
            limite_da_resposta: limites.resposta,
        })
    }

    async fn pedir(&self, pedido: Pedido) -> Result<Resposta, Falha> {
        self.receber(pedido).await?.json()
    }

    async fn receber(&self, pedido: Pedido) -> Result<Recebida, Falha> {
        let metodo = match pedido.metodo.as_str() {
            "GET" => Method::GET,
            "POST" => Method::POST,
            "PUT" => Method::PUT,
            "DELETE" => Method::DELETE,
            _ => return Err(Falha::PedidoRecusado),
        };
        let alvo =
            montar_alvo(&self.ligacao.endereco, &pedido.caminho).ok_or(Falha::PedidoRecusado)?;
        let mut http = self.http.request(metodo, alvo);
        if let Some(testemunho) = pedido.testemunho {
            http = http.bearer_auth(testemunho);
        }
        if let Some(corpo) = pedido.corpo {
            http = http.json(&corpo);
        }
        let mut resposta = http.send().await.map_err(classificar)?;
        let estado = resposta.status().as_u16();
        let pdf = resposta
            .headers()
            .get(CONTENT_TYPE)
            .is_some_and(|t| t.as_bytes().starts_with(b"application/pdf"));
        let mut bytes = Vec::new();
        while let Some(bloco) = resposta.chunk().await.map_err(classificar)? {
            if bytes.len() + bloco.len() > self.limite_da_resposta {
                return Err(Falha::RespostaInvalida);
            }
            bytes.extend_from_slice(&bloco);
        }
        Ok(Recebida { estado, pdf, bytes })
    }
}

fn classificar(erro: reqwest::Error) -> Falha {
    if erro.is_builder() {
        // O testemunho não cabe num cabeçalho HTTP: nada saiu daqui.
        Falha::PedidoRecusado
    } else if e_do_certificado(&erro) {
        Falha::CertificadoInesperado
    } else {
        Falha::ServidorInacessivel
    }
}

fn ler_origem(endereco: &str) -> Option<String> {
    let endereco = endereco.trim();
    if endereco.contains(['\\', '@', '?', '#']) || endereco.contains(char::is_whitespace) {
        return None;
    }
    let url = Url::parse(endereco).ok()?;
    let so_origem = url.scheme() == "https" && url.path() == "/";
    so_origem.then(|| url.origin().ascii_serialization())
}

/// A impressão como se guarda e em bytes.
fn ler_impressao(escrita: &str) -> Option<(String, Impressao)> {
    let limpa: String = escrita
        .chars()
        .filter(|c| !c.is_whitespace() && *c != ':')
        .map(|c| c.to_ascii_lowercase())
        .collect();
    if limpa.len() != 64 || !limpa.bytes().all(|b| b.is_ascii_hexdigit()) {
        return None;
    }
    let mut impressao = Impressao::default();
    for (i, byte) in impressao.iter_mut().enumerate() {
        *byte = u8::from_str_radix(&limpa[2 * i..2 * i + 2], 16).ok()?;
    }
    Some((limpa, impressao))
}

/// Só aceita um caminho que o leitor de URL deixe intacto: se o altera, é porque continha
/// «..», «\» ou outra forma de sair de `/api/v1`.
fn montar_alvo(origem: &str, caminho: &str) -> Option<Url> {
    let (antes_da_consulta, _) = caminho.split_once('?').unwrap_or((caminho, ""));
    let esperado = format!("/api/v1{antes_da_consulta}");
    let alvo = Url::parse(&format!("{origem}/api/v1{caminho}")).ok()?;
    let intacto = antes_da_consulta.starts_with('/')
        && alvo.origin().ascii_serialization() == origem
        && alvo.path() == esperado
        && alvo.fragment().is_none();
    // O servidor pode descodificar antes de resolver o caminho, e o Tomcat ignora o que segue «;».
    let ambiguo = antes_da_consulta.contains("//")
        || antes_da_consulta.contains(';')
        || antes_da_consulta.split('%').skip(1).any(escape_recusado);
    (intacto && !ambiguo).then_some(alvo)
}

/// `resto` é o que vem a seguir a «%».
fn escape_recusado(resto: &str) -> bool {
    let byte = resto
        .get(..2)
        .filter(|h| h.bytes().all(|b| b.is_ascii_hexdigit()))
        .and_then(|h| u8::from_str_radix(h, 16).ok());
    byte.is_none_or(|b| b.is_ascii_control() || b"./\\;%".contains(&b))
}
