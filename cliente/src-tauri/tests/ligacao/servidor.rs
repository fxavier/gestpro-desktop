//! Servidor TLS verdadeiro em 127.0.0.1, com chaves criadas em cada teste.

use std::net::SocketAddr;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex, PoisonError};

use gestpro_cliente::ligacao::Ligacao;
use rcgen::{CertificateParams, KeyPair, PKCS_ECDSA_P256_SHA256, PublicKeyData};
use rustls::crypto::ring;
use rustls::pki_types::{PrivateKeyDer, PrivatePkcs8KeyDer};
use rustls::server::{ClientHello, ResolvesServerCert};
use rustls::sign::CertifiedKey;
use rustls::{ServerConfig, SupportedProtocolVersion};
use sha2::{Digest, Sha256};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpListener;
use tokio_rustls::TlsAcceptor;

#[expect(deprecated)] // Ver src/certificado.rs.
fn criptografia() -> Arc<rustls::crypto::CryptoProvider> {
    Arc::new(ring::default_provider())
}

#[derive(Clone)]
pub enum Comportamento {
    // A tudo menos a /saude, que responde sempre.
    /// Devolve estes bytes, tal e qual, e fecha.
    Responde(Vec<u8>),
    /// Devolve os cabeçalhos e nunca pára de enviar o corpo.
    SemFim,
    /// Recebe o pedido e nunca responde.
    Cala,
    /// Só no ensaio: o que corresponde ao princípio do caminho, trocável a meio. `true`: pára sem fechar.
    #[allow(dead_code)]
    Rotas(Arc<Mutex<Vec<(String, Vec<u8>, bool)>>>),
    /// Recebe o pedido e fecha sem responder, como a rede que cai depois do COMMIT. À entrada responde.
    CortaMenosASessao,
}

pub struct ServidorDeTeste {
    pub morada: SocketAddr,
    chave: KeyPair,
    apresenta: Arc<Apresenta>,
    recebido: Arc<Mutex<Vec<u8>>>,
    ligacoes: Arc<AtomicUsize>,
}

#[derive(Debug)]
struct Apresenta(Mutex<Arc<CertifiedKey>>);

impl ResolvesServerCert for Apresenta {
    fn resolve(&self, _: ClientHello<'_>) -> Option<Arc<CertifiedKey>> {
        Some(
            self.0
                .lock()
                .unwrap_or_else(PoisonError::into_inner)
                .clone(),
        )
    }
}

pub fn nova_chave() -> KeyPair {
    KeyPair::generate_for(&PKCS_ECDSA_P256_SHA256).expect("chave")
}

pub fn json(estado: &str, corpo: &str) -> Comportamento {
    Comportamento::Responde(
        format!(
            "HTTP/1.1 {estado}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{corpo}",
            corpo.len()
        )
        .into_bytes(),
    )
}

impl ServidorDeTeste {
    pub async fn novo(comportamento: Comportamento) -> Self {
        Self::com_versoes(comportamento, rustls::ALL_VERSIONS).await
    }

    pub async fn com_versoes(
        comportamento: Comportamento,
        versoes: &[&'static SupportedProtocolVersion],
    ) -> Self {
        let chave = nova_chave();
        let apresenta = Arc::new(Apresenta(Mutex::new(certificado(&chave, &chave))));
        let configuracao = ServerConfig::builder_with_provider(criptografia())
            .with_protocol_versions(versoes)
            .expect("versões")
            .with_no_client_auth()
            .with_cert_resolver(apresenta.clone());

        let escuta = TcpListener::bind("127.0.0.1:0").await.expect("porto");
        let morada = escuta.local_addr().expect("morada");
        let recebido = Arc::new(Mutex::new(Vec::new()));
        let aceitador = TlsAcceptor::from(Arc::new(configuracao));
        let registo = recebido.clone();
        let ligacoes = Arc::new(AtomicUsize::new(0));
        let contador = ligacoes.clone();
        tokio::spawn(async move {
            while let Ok((tcp, _)) = escuta.accept().await {
                contador.fetch_add(1, Ordering::SeqCst);
                let (aceitador, registo, comportamento) =
                    (aceitador.clone(), registo.clone(), comportamento.clone());
                tokio::spawn(async move {
                    let Ok(mut tls) = aceitador.accept(tcp).await else {
                        return;
                    };
                    let mut pedido = Vec::new();
                    let mut bloco = [0; 4096];
                    while !completo(&pedido) {
                        match tls.read(&mut bloco).await {
                            Ok(n) if n > 0 => {
                                pedido.extend_from_slice(&bloco[..n]);
                                registo
                                    .lock()
                                    .unwrap_or_else(PoisonError::into_inner)
                                    .extend_from_slice(&bloco[..n]);
                            }
                            _ => return,
                        }
                    }
                    let comportamento = if pedido.starts_with(b"GET /api/v1/saude ") {
                        // Base de dados em baixo: não impede de definir a ligação.
                        json("503 Service Unavailable", "{}")
                    } else {
                        comportamento
                    };
                    match comportamento {
                        Comportamento::Responde(bytes) => {
                            let _ = tls.write_all(&bytes).await;
                            let _ = tls.shutdown().await;
                        }
                        Comportamento::SemFim => {
                            let _ = tls.write_all(b"HTTP/1.1 200 OK\r\n\r\n").await;
                            while tls.write_all(&[b' '; 1024]).await.is_ok() {}
                        }
                        Comportamento::CortaMenosASessao => {
                            if pedido.starts_with(b"POST /api/v1/sessao ") {
                                let Comportamento::Responde(bytes) = json("201 Created", "{}")
                                else {
                                    return;
                                };
                                let _ = tls.write_all(&bytes).await;
                            }
                            let _ = tls.shutdown().await;
                        }
                        Comportamento::Rotas(rotas) => {
                            let pedido = String::from_utf8_lossy(&pedido).into_owned();
                            let rota = rotas
                                .lock()
                                .unwrap_or_else(PoisonError::into_inner)
                                .iter()
                                .find(|(inicio, ..)| pedido.starts_with(&format!("GET {inicio}")))
                                .cloned();
                            let Some((_, bytes, para)) = rota else { return };
                            let _ = tls.write_all(&bytes).await;
                            let _ = tls.flush().await;
                            if para {
                                std::future::pending::<()>().await;
                            }
                            let _ = tls.shutdown().await;
                        }
                        Comportamento::Cala => std::future::pending().await,
                    }
                });
            }
        });
        Self {
            morada,
            chave,
            apresenta,
            recebido,
            ligacoes,
        }
    }

    pub fn ligacao(&self) -> Ligacao {
        Ligacao {
            endereco: format!("https://{}", self.morada),
            impressao_digital: impressao(&self.chave),
        }
    }

    pub fn chave(&self) -> &KeyPair {
        &self.chave
    }

    /// A partir de agora apresenta o certificado de `do_certificado`, mas assina com `que_assina`.
    pub fn apresentar(&self, do_certificado: &KeyPair, que_assina: &KeyPair) {
        *self
            .apresenta
            .0
            .lock()
            .unwrap_or_else(PoisonError::into_inner) = certificado(do_certificado, que_assina);
    }

    /// Quantas ligações TCP recebeu.
    pub fn ligacoes(&self) -> usize {
        self.ligacoes.load(Ordering::SeqCst)
    }

    /// Tudo o que chegou já decifrado, de todas as ligações.
    pub fn recebido(&self) -> String {
        let bytes = self.recebido.lock().unwrap_or_else(PoisonError::into_inner);
        String::from_utf8_lossy(&bytes).into_owned()
    }
}

fn certificado(do_certificado: &KeyPair, que_assina: &KeyPair) -> Arc<CertifiedKey> {
    // Nome e validade errados de propósito: pelo contrato não contam.
    let mut dados = CertificateParams::new(vec!["outro.nome".to_owned()]).expect("dados");
    dados.not_before = rcgen::date_time_ymd(2001, 1, 1);
    dados.not_after = rcgen::date_time_ymd(2002, 1, 1);
    let certificado = dados.self_signed(do_certificado).expect("certificado");
    let privada = PrivateKeyDer::Pkcs8(PrivatePkcs8KeyDer::from(que_assina.serialize_der()));
    let assinatura = ring::sign::any_supported_type(&privada).expect("chave de assinatura");
    Arc::new(CertifiedKey::new(
        vec![certificado.der().clone()],
        assinatura,
    ))
}

pub fn impressao(chave: &KeyPair) -> String {
    Sha256::digest(chave.subject_public_key_info())
        .iter()
        .map(|b| format!("{b:02x}"))
        .collect()
}

fn completo(pedido: &[u8]) -> bool {
    let texto = String::from_utf8_lossy(pedido).to_ascii_lowercase();
    let Some((cabecalhos, corpo)) = texto.split_once("\r\n\r\n") else {
        return false;
    };
    let tamanho = cabecalhos
        .lines()
        .find_map(|l| l.strip_prefix("content-length: "))
        .and_then(|n| n.parse().ok())
        .unwrap_or(0);
    corpo.len() >= tamanho
}
