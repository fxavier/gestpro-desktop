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
use reqwest::{Client, Method, Response};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use url::Url;

use crate::certificado::{Impressao, acaso, configurar_tls, e_do_certificado};

const POSTO: HeaderName = HeaderName::from_static("x-gestpro-posto");
const APROVADOR: HeaderName = HeaderName::from_static("x-gestpro-aprovador");
const PIN_DO_APROVADOR: HeaderName = HeaderName::from_static("x-gestpro-aprovacao");

/// Caracteres do segredo do Posto.
const SEGREDO: usize = 43;

/// O prazo de um ficheiro que se grava à medida que chega. Só o silêncio do servidor o encurta.
const PRAZO_DA_DESCARGA: Duration = Duration::from_secs(24 * 3600);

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

/// O que fica no disco: a ligação e o segredo do Posto. Sem ele o ficheiro não serve.
#[derive(Serialize, Deserialize)]
struct Guardada {
    #[serde(flatten)]
    ligacao: Ligacao,
    posto: String,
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
    DocumentoNaoGuardado,
}

/// Um ficheiro do tipo pedido, ou o que o servidor respondeu em vez dele.
pub enum Documento {
    Ficheiro(Vec<u8>),
    Recusado(Resposta),
}

struct Recebida {
    estado: u16,
    do_tipo: bool,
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

/// A ligação em uso, já validada. O segredo do Posto já está no disco.
#[derive(Clone)]
struct Activa {
    ligacao: Ligacao,
    posto: HeaderValue,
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
        Self {
            activa: Mutex::new(ler_guardada(&ficheiro, limites)),
            ficheiro,
            limites,
        }
    }

    pub fn obter(&self) -> Option<Ligacao> {
        self.activa().as_ref().map(|a| a.ligacao.clone())
    }

    pub async fn definir(&self, ligacao: Ligacao) -> Result<(), Falha> {
        let (impressao, _) =
            ler_impressao(&ligacao.impressao_digital).ok_or(Falha::LigacaoInvalida)?;
        // O segredo é da Instalação com aquele certificado: outra nunca o pode receber.
        // Primeiro o do disco: outra janela da aplicação pode já ter emparelhado este Posto.
        let mantido = ler_guardada(&self.ficheiro, self.limites)
            .or_else(|| self.activa().clone())
            .filter(|a| a.ligacao.impressao_digital == impressao)
            .map(|a| a.posto);
        let criado = mantido.is_none();
        let posto = mantido
            .or_else(novo_segredo)
            .ok_or(Falha::PostoNaoGuardado)?;
        let nova = Activa::nova(&ligacao, posto, self.limites)?;
        if criado {
            // Antes de o usar: uma resposta perdida não pode levar um segredo que só o servidor conhece. Fica ao lado,
            // e a ligação anterior continua até se confirmar o certificado da nova.
            self.escrever(&nova).map_err(|_| Falha::PostoNaoGuardado)?;
        }
        // Qualquer estado serve, mesmo 503: o que se confirma é o certificado. O corpo tem de ser JSON ou vazio.
        let confirmada = nova
            .pedir(Pedido {
                metodo: "GET".to_owned(),
                caminho: "/saude".to_owned(),
                testemunho: None,
                corpo: None,
                aprovacao: None,
            })
            .await;
        if let Err(falha) = confirmada {
            if criado {
                let _ = fs::remove_file(self.provisorio());
            }
            return Err(falha);
        }
        let mut activa = self.activa();
        self.escrever(&nova)
            .and_then(|()| fs::rename(self.provisorio(), &self.ficheiro))
            .map_err(|_| Falha::LigacaoNaoGuardada)?;
        *activa = Some(nova);
        Ok(())
    }

    pub async fn pedir(&self, pedido: Pedido) -> Result<Resposta, Falha> {
        let activa = self.activa().clone().ok_or(Falha::SemLigacao)?;
        activa.pedir(pedido).await
    }

    /// Um `GET` de um ficheiro: um 200 que não seja deste tipo não passa por ele.
    pub async fn pedir_ficheiro(
        &self,
        caminho: String,
        testemunho: String,
        tipo: &str,
    ) -> Result<Documento, Falha> {
        let activa = self.activa().clone().ok_or(Falha::SemLigacao)?;
        let resposta = activa.enviar(obter(caminho, testemunho), None).await?;
        let recebida = activa.ler(resposta, tipo).await?;
        match recebida.estado {
            200 if recebida.do_tipo => Ok(Documento::Ficheiro(recebida.bytes)),
            200 => Err(Falha::RespostaInvalida),
            _ => recebida.json().map(Documento::Recusado),
        }
    }

    /// Como `pedir_ficheiro`, mas sem limite de tamanho nem de duração: entrega cada bloco a `gravar` e não guarda nenhum.
    /// Só há `Ok(None)` se o corpo chegou ao fim: um que o servidor corte a meio é uma falha.
    pub async fn descarregar(
        &self,
        caminho: String,
        testemunho: String,
        tipo: &str,
        mut gravar: impl FnMut(&[u8]) -> Result<(), Falha>,
    ) -> Result<Option<Resposta>, Falha> {
        let activa = self.activa().clone().ok_or(Falha::SemLigacao)?;
        let mut resposta = activa
            .enviar(obter(caminho, testemunho), Some(PRAZO_DA_DESCARGA))
            .await?;
        if resposta.status() != 200 {
            return activa.ler(resposta, tipo).await?.json().map(Some);
        }
        if !e_do_tipo(&resposta, tipo) {
            return Err(Falha::RespostaInvalida);
        }
        gravar(&[])?;
        while let Some(bloco) = resposta.chunk().await.map_err(classificar)? {
            gravar(&bloco)?;
        }
        Ok(None)
    }

    fn provisorio(&self) -> PathBuf {
        self.ficheiro.with_extension("novo")
    }

    /// Escreve ao lado, para depois se trocar: uma falha a meio nunca estraga a ligação anterior.
    fn escrever(&self, activa: &Activa) -> io::Result<()> {
        let posto = activa.posto.to_str().map_err(io::Error::other)?;
        let conteudo = serde_json::to_vec(&Guardada {
            ligacao: activa.ligacao.clone(),
            posto: posto.to_owned(),
        })?;
        if let Some(pasta) = self.ficheiro.parent() {
            fs::create_dir_all(pasta)?;
        }
        let novo = self.provisorio();
        // Sempre um ficheiro novo: as permissões só se aplicam ao criar, e pode ter sobrado um.
        match fs::remove_file(&novo) {
            Err(erro) if erro.kind() != io::ErrorKind::NotFound => return Err(erro),
            _ => {}
        }
        let mut opcoes = OpenOptions::new();
        opcoes.write(true).create_new(true);
        // Em Windows a pasta local da aplicação já só a lê a conta do utilizador.
        #[cfg(unix)]
        std::os::unix::fs::OpenOptionsExt::mode(&mut opcoes, 0o600);
        let mut escrita = opcoes.open(&novo)?;
        escrita.write_all(&conteudo)?;
        escrita.sync_all()
    }

    fn activa(&self) -> MutexGuard<'_, Option<Activa>> {
        self.activa.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

impl Activa {
    fn nova(ligacao: &Ligacao, posto: HeaderValue, limites: Limites) -> Result<Self, Falha> {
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
            .read_timeout(limites.pedido)
            .build()
            .expect("configuração HTTP fixa");
        Ok(Self {
            ligacao: Ligacao {
                endereco,
                impressao_digital,
            },
            posto,
            http,
            limite_da_resposta: limites.resposta,
        })
    }

    async fn pedir(&self, pedido: Pedido) -> Result<Resposta, Falha> {
        let resposta = self.enviar(pedido, None).await?;
        self.ler(resposta, "").await?.json()
    }

    /// `prazo` é o do pedido inteiro, em vez do do contrato.
    async fn enviar(&self, pedido: Pedido, prazo: Option<Duration>) -> Result<Response, Falha> {
        let metodo = match pedido.metodo.as_str() {
            "GET" => Method::GET,
            "POST" => Method::POST,
            "PUT" => Method::PUT,
            "DELETE" => Method::DELETE,
            _ => return Err(Falha::PedidoRecusado),
        };
        let alvo =
            montar_alvo(&self.ligacao.endereco, &pedido.caminho).ok_or(Falha::PedidoRecusado)?;
        let mut http = self
            .http
            .request(metodo, alvo)
            .header(POSTO, self.posto.clone());
        if let Some(testemunho) = pedido.testemunho {
            http = http.bearer_auth(testemunho);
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
        if let Some(prazo) = prazo {
            http = http.timeout(prazo);
        }
        http.send().await.map_err(classificar)
    }

    async fn ler(&self, mut resposta: Response, tipo: &str) -> Result<Recebida, Falha> {
        let estado = resposta.status().as_u16();
        let do_tipo = e_do_tipo(&resposta, tipo);
        let mut bytes = Vec::new();
        while let Some(bloco) = resposta.chunk().await.map_err(classificar)? {
            if bytes.len() + bloco.len() > self.limite_da_resposta {
                return Err(Falha::RespostaInvalida);
            }
            bytes.extend_from_slice(&bloco);
        }
        Ok(Recebida {
            estado,
            do_tipo,
            bytes,
        })
    }
}

fn obter(caminho: String, testemunho: String) -> Pedido {
    Pedido {
        metodo: "GET".to_owned(),
        caminho,
        testemunho: Some(testemunho),
        corpo: None,
        aprovacao: None,
    }
}

fn e_do_tipo(resposta: &Response, tipo: &str) -> bool {
    resposta
        .headers()
        .get(CONTENT_TYPE)
        .is_some_and(|t| t.as_bytes().starts_with(tipo.as_bytes()))
}

fn ler_guardada(ficheiro: &Path, limites: Limites) -> Option<Activa> {
    let guardada: Guardada = serde_json::from_slice(&fs::read(ficheiro).ok()?).ok()?;
    // Um segredo cortado nunca seria aceite: vale como nenhum, e cria-se outro.
    let posto = Some(guardada.posto).filter(|p| p.len() == SEGREDO)?;
    Activa::nova(&guardada.ligacao, secreto(&posto)?, limites).ok()
}

/// Marcado para nenhuma biblioteca o escrever nos registos. `None` se não couber num cabeçalho.
fn secreto(valor: &str) -> Option<HeaderValue> {
    let mut valor = HeaderValue::from_str(valor).ok()?;
    valor.set_sensitive(true);
    Some(valor)
}

/// 256 bits em base64url, sem «=»: 43 caracteres.
fn novo_segredo() -> Option<HeaderValue> {
    const ALFABETO: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    let mut bytes = [0; 33]; // o último só completa o grupo de três
    acaso(&mut bytes[..32])?;
    let texto: String = bytes
        .as_chunks()
        .0
        .iter()
        .flat_map(|&[a, b, c]| {
            let n = u32::from_be_bytes([0, a, b, c]);
            [18, 12, 6, 0].map(|d| char::from(ALFABETO[(n >> d) as usize & 63]))
        })
        .take(SEGREDO)
        .collect();
    secreto(&texto)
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
