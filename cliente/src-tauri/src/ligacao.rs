//! Ligação ao servidor. Contrato em docs/contratos/ligacao-nativa.md.
//!
//! `Pedido`, `Resposta`, `Guardada` e `Activa` não têm `Debug` de propósito: levam testemunhos, palavras-passe, PIN e
//! o segredo do Posto.

use std::fs::{self, OpenOptions};
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard, PoisonError};
use std::time::Duration;

use reqwest::header::{CONTENT_TYPE, HeaderName, HeaderValue};
use reqwest::redirect::Policy;
use reqwest::{Client, Method};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use url::Url;

use crate::certificado::{Impressao, configurar_tls, e_do_certificado};

const POSTO: HeaderName = HeaderName::from_static("x-gestpro-posto");
const POSTO_NOVO: HeaderName = HeaderName::from_static("x-gestpro-posto-novo");
const APROVADOR: HeaderName = HeaderName::from_static("x-gestpro-aprovador");
const PIN_DO_APROVADOR: HeaderName = HeaderName::from_static("x-gestpro-aprovacao");

/// Quem aprova este pedido, com o seu PIN. Vai só neste e não se guarda.
#[derive(Deserialize)]
pub struct Aprovacao {
    pub utilizador: String,
    pub pin: String,
}

#[derive(Deserialize)]
pub struct Pedido {
    pub metodo: String,
    pub caminho: String,
    pub testemunho: Option<String>,
    pub corpo: Option<Value>,
    pub aprovacao: Option<Aprovacao>,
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

/// O que fica no disco: a ligação e, depois do Emparelhamento, o segredo do Posto.
#[derive(Serialize, Deserialize)]
struct Guardada {
    #[serde(flatten)]
    ligacao: Ligacao,
    #[serde(skip_serializing_if = "Option::is_none")]
    posto: Option<String>,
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
    PostoNaoGuardado,
}

/// Um PDF, ou o que o servidor respondeu em vez dele.
pub enum Documento {
    Pdf(Vec<u8>),
    Recusado(Resposta),
}

struct Recebida {
    estado: u16,
    pdf: bool,
    posto_novo: Option<HeaderValue>,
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
    posto: Option<HeaderValue>,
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
            .and_then(|guardada: Guardada| {
                let mut activa = Activa::nova(&guardada.ligacao, limites).ok()?;
                activa.posto = guardada.posto.and_then(|s| secreto(&s));
                Some(activa)
            });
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
        let mut nova = Activa::nova(&ligacao, self.limites)?;
        // Qualquer estado serve, mesmo 503: o que se confirma é o certificado. O corpo tem de ser JSON ou vazio.
        nova.pedir(Pedido {
            metodo: "GET".to_owned(),
            caminho: "/saude".to_owned(),
            testemunho: None,
            corpo: None,
            aprovacao: None,
        })
        .await?;
        let mut activa = self.activa();
        // O segredo é da Instalação com aquele certificado: outra nunca o pode receber.
        nova.posto = activa
            .as_ref()
            .filter(|a| a.ligacao.impressao_digital == nova.ligacao.impressao_digital)
            .and_then(|a| a.posto.clone());
        self.guardar(&nova).map_err(|_| Falha::LigacaoNaoGuardada)?;
        *activa = Some(nova);
        Ok(())
    }

    pub async fn pedir(&self, pedido: Pedido) -> Result<Resposta, Falha> {
        let activa = self.activa().clone().ok_or(Falha::SemLigacao)?;
        let mut recebida = activa.receber(pedido).await?;
        if let Some(segredo) = recebida.posto_novo.take() {
            self.guardar_posto(&activa.ligacao, segredo)?;
        }
        recebida.json()
    }

    /// Se o disco falhar, serve ainda até a aplicação fechar, mas quem pediu fica a saber.
    fn guardar_posto(&self, de: &Ligacao, segredo: HeaderValue) -> Result<(), Falha> {
        let mut activa = self.activa();
        // Entretanto pode ter-se escolhido outro servidor.
        let actual = activa
            .as_mut()
            .filter(|a| a.ligacao.impressao_digital == de.impressao_digital)
            .ok_or(Falha::PostoNaoGuardado)?;
        actual.posto = Some(segredo);
        self.guardar(actual).map_err(|_| Falha::PostoNaoGuardado)
    }

    pub async fn pedir_pdf(&self, caminho: String, testemunho: String) -> Result<Documento, Falha> {
        let activa = self.activa().clone().ok_or(Falha::SemLigacao)?;
        let recebida = activa
            .receber(Pedido {
                metodo: "GET".to_owned(),
                caminho,
                testemunho: Some(testemunho),
                corpo: None,
                aprovacao: None,
            })
            .await?;
        match (recebida.estado, recebida.pdf) {
            (200, true) => Ok(Documento::Pdf(recebida.bytes)),
            (200, false) => Err(Falha::RespostaInvalida),
            _ => recebida.json().map(Documento::Recusado),
        }
    }

    /// Escreve ao lado e troca, para uma falha a meio nunca estragar a ligação anterior.
    fn guardar(&self, activa: &Activa) -> io::Result<()> {
        let posto = activa.posto.as_ref().map(HeaderValue::to_str).transpose();
        let conteudo = serde_json::to_vec(&Guardada {
            ligacao: activa.ligacao.clone(),
            posto: posto.map_err(io::Error::other)?.map(str::to_owned),
        })?;
        if let Some(pasta) = self.ficheiro.parent() {
            fs::create_dir_all(pasta)?;
        }
        let novo = self.ficheiro.with_extension("novo");
        // Sempre um ficheiro novo: as permissões só se aplicam ao criar, e pode ter sobrado um.
        match fs::remove_file(&novo) {
            Err(erro) if erro.kind() != io::ErrorKind::NotFound => return Err(erro),
            _ => {}
        }
        let mut opcoes = OpenOptions::new();
        opcoes.write(true).create_new(true);
        // Em Windows a pasta de configuração já só a lê a conta do utilizador.
        #[cfg(unix)]
        std::os::unix::fs::OpenOptionsExt::mode(&mut opcoes, 0o600);
        let mut escrita = opcoes.open(&novo)?;
        escrita.write_all(&conteudo)?;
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
            posto: None,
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
        if let Some(posto) = &self.posto {
            http = http.header(POSTO, posto.clone());
        }
        if let Some(Aprovacao { utilizador, pin }) = pedido.aprovacao {
            let utilizador = secreto(&utilizador).ok_or(Falha::PedidoRecusado)?;
            let pin = secreto(&pin).ok_or(Falha::PedidoRecusado)?;
            http = http
                .header(APROVADOR, utilizador)
                .header(PIN_DO_APROVADOR, pin);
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
        let posto_novo = resposta
            .headers()
            .get(POSTO_NOVO)
            .filter(|_| resposta.status().is_success())
            .and_then(|s| secreto(s.to_str().ok()?));
        let mut bytes = Vec::new();
        while let Some(bloco) = resposta.chunk().await.map_err(classificar)? {
            if bytes.len() + bloco.len() > self.limite_da_resposta {
                return Err(Falha::RespostaInvalida);
            }
            bytes.extend_from_slice(&bloco);
        }
        Ok(Recebida {
            estado,
            pdf,
            posto_novo,
            bytes,
        })
    }
}

/// Marcado para nenhuma biblioteca o escrever nos registos. `None` se não couber num cabeçalho.
fn secreto(valor: &str) -> Option<HeaderValue> {
    let mut valor = HeaderValue::from_str(valor).ok()?;
    valor.set_sensitive(true);
    Some(valor)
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
