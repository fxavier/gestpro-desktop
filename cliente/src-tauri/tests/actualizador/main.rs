//! ENSAIO descartável: o plugin de actualização contra um servidor HTTPS de certificado auto-assinado.
//! Nunca se chama `install` com um pacote válido: numa máquina de trabalho, instalava.

#[allow(dead_code)]
#[path = "../ligacao/servidor.rs"]
mod servidor;

use std::io::Cursor;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use base64::Engine;
use base64::engine::general_purpose::STANDARD;
use gestpro_cliente::actualizador::{Recusa, descarregar, preparar, procurar};
use minisign::KeyPair;
use serde_json::{Value, json};
use servidor::{Comportamento, ServidorDeTeste, nova_chave};
use tauri::test::{MockRuntime, mock_builder, mock_context, noop_assets};
use tauri_plugin_updater::{Error, Update, UpdaterBuilder};

const PACOTE: &[u8] = b"um pacote que so se confere e nunca se instala";
const MANIFESTO: &str = "/api/v1/postos/actualizacao?";
const FICHEIRO: &str = "/api/v1/postos/actualizacao/pacote";
const MAXIMO: u64 = 1_000_000;

type Rotas = Arc<Mutex<Vec<(String, Vec<u8>, bool)>>>;

struct Ensaio {
    app: tauri::App<MockRuntime>,
    servidor: ServidorDeTeste,
    rotas: Rotas,
    chave: KeyPair,
}

fn nova_assinante() -> KeyPair {
    KeyPair::generate_unencrypted_keypair(minisign::KeyAlgorithm::Ed25519).expect("par efémero")
}

/// Como o `tauri signer sign`: a assinatura minisign inteira, em base64.
fn assinar(chave: &KeyPair, pacote: &[u8], versao: Option<&str>) -> String {
    let comentario = match versao {
        Some(versao) => format!("timestamp:1\tfile:pacote\tversion:{versao}"),
        None => "timestamp:1\tfile:pacote".to_owned(),
    };
    let caixa = minisign::sign(
        None,
        &chave.sk,
        Cursor::new(pacote),
        Some(&comentario),
        None,
    );
    STANDARD.encode(caixa.expect("assinatura").into_string())
}

fn http(estado: &str, corpo: &[u8]) -> Vec<u8> {
    let mut tudo = format!(
        "HTTP/1.1 {estado}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        corpo.len()
    )
    .into_bytes();
    tudo.extend_from_slice(corpo);
    tudo
}

impl Ensaio {
    /// A aplicação está na 1.2.3.
    async fn novo() -> Self {
        let rotas = Rotas::default();
        let servidor = ServidorDeTeste::novo(Comportamento::Rotas(rotas.clone())).await;
        let chave = nova_assinante();
        let publica = STANDARD.encode(chave.pk.to_box().expect("pública").into_string());
        let mut contexto = mock_context(noop_assets());
        contexto.package_info_mut().version = "1.2.3".parse().expect("versão");
        contexto.config_mut().plugins.0.insert(
            "updater".to_owned(),
            json!({ "pubkey": publica, "requireSignedVersion": true }),
        );
        let app = mock_builder()
            .plugin(tauri_plugin_updater::Builder::new().build())
            .build(contexto)
            .expect("aplicação");
        let ensaio = Self {
            app,
            servidor,
            rotas,
            chave,
        };
        ensaio.anunciar("1.3.0", &assinar(&ensaio.chave, PACOTE, Some("1.3.0")));
        ensaio
    }

    fn servir(&self, manifesto: Vec<u8>, pacote: Vec<u8>, para: bool) {
        *self.rotas.lock().expect("rotas") = vec![
            (MANIFESTO.to_owned(), manifesto, false),
            (FICHEIRO.to_owned(), pacote, para),
        ];
    }

    fn manifesto(&self, versao: &str, assinatura: &str) -> Value {
        json!({
            "version": versao,
            "url": format!("https://{}{FICHEIRO}", self.servidor.morada),
            "signature": assinatura,
        })
    }

    fn anunciar(&self, versao: &str, assinatura: &str) {
        let manifesto = self.manifesto(versao, assinatura).to_string();
        self.servir(
            http("200 OK", manifesto.as_bytes()),
            http("200 OK", PACOTE),
            false,
        );
    }

    fn builder(&self) -> UpdaterBuilder {
        preparar(&self.app, &self.servidor.ligacao(), Duration::from_secs(1))
    }

    async fn procurar(&self) -> Result<Option<Update>, Recusa> {
        procurar(self.builder()).await
    }

    async fn encontrar(&self) -> Update {
        self.procurar()
            .await
            .expect("procura")
            .expect("há uma nova")
    }
}

#[tokio::test]
async fn certificado_certo_descarrega_e_confere() {
    let ensaio = Ensaio::novo().await;
    let update = ensaio.encontrar().await;
    assert_eq!(update.version, "1.3.0");
    assert_eq!(descarregar(&update, MAXIMO).await.expect("pacote"), PACOTE);
    println!("PEDIDOS:\n{}", ensaio.servidor.recebido());
}

#[tokio::test]
async fn outro_certificado_e_recusado_no_manifesto_e_na_descarga() {
    let ensaio = Ensaio::novo().await;
    let update = ensaio.encontrar().await;
    let antes = ensaio.servidor.recebido();
    let outra = nova_chave();
    ensaio.servidor.apresentar(&outra, &outra);
    assert!(matches!(ensaio.procurar().await, Err(Recusa::Certificado)));
    assert!(matches!(
        descarregar(&update, MAXIMO).await,
        Err(Recusa::Certificado)
    ));
    assert_eq!(ensaio.servidor.recebido(), antes, "nada chegou ao servidor");
}

/// Prova também que os outros testes passam só com o nosso `ring`: não há provedor global no processo.
#[tokio::test]
#[should_panic(expected = "No rustls crypto provider is configured")]
async fn sem_configure_client_nao_ha_criptografia() {
    use tauri_plugin_updater::UpdaterExt;
    let ensaio = Ensaio::novo().await;
    let endereco = format!("https://{}{MANIFESTO}", ensaio.servidor.morada);
    let simples = ensaio
        .app
        .updater_builder()
        .endpoints(vec![endereco.parse().expect("url")])
        .expect("https");
    let _ = procurar(simples).await;
}

#[tokio::test]
async fn um_octeto_trocado_e_recusado_ao_descarregar_e_ao_instalar() {
    let ensaio = Ensaio::novo().await;
    let update = ensaio.encontrar().await;
    let mut trocado = PACOTE.to_vec();
    trocado[7] ^= 1;
    ensaio.servir(vec![], http("200 OK", &trocado), false);
    assert!(matches!(
        descarregar(&update, MAXIMO).await,
        Err(Recusa::Plugin(Error::Minisign(_)))
    ));
    // Entre a descarga e a instalação também: `install` volta a conferir.
    assert!(matches!(update.install(&trocado), Err(Error::Minisign(_))));
}

#[tokio::test]
async fn assinatura_de_outra_chave_e_recusada() {
    let ensaio = Ensaio::novo().await;
    ensaio.anunciar("1.3.0", &assinar(&nova_assinante(), PACOTE, Some("1.3.0")));
    let update = ensaio.encontrar().await;
    assert!(matches!(
        descarregar(&update, MAXIMO).await,
        Err(Recusa::Plugin(Error::Minisign(_)))
    ));
}

#[tokio::test]
async fn versao_igual_ou_menor_nao_se_oferece() {
    let ensaio = Ensaio::novo().await;
    for versao in ["1.2.3", "1.2.2", "0.9.0", "1.2.3-beta.1", "1.2.3+1"] {
        ensaio.anunciar(versao, &assinar(&ensaio.chave, PACOTE, Some(versao)));
        let oferecida = ensaio.procurar().await.expect("procura").map(|u| u.version);
        println!("{versao}: {oferecida:?}");
        if versao != "1.2.3+1" {
            assert_eq!(oferecida, None, "{versao}");
        }
    }
    ensaio.servir(http("204 No Content", b""), vec![], false);
    assert!(ensaio.procurar().await.expect("204").is_none());
}

#[tokio::test]
async fn um_pacote_antigo_anunciado_como_novo_e_recusado() {
    let ensaio = Ensaio::novo().await;
    ensaio.anunciar("9.0.0", &assinar(&ensaio.chave, PACOTE, Some("1.0.0")));
    let update = ensaio.encontrar().await;
    assert!(matches!(
        descarregar(&update, MAXIMO).await,
        Err(Recusa::Plugin(Error::SignedVersionMismatch { .. }))
    ));
    ensaio.anunciar("9.0.0", &assinar(&ensaio.chave, PACOTE, None));
    let update = ensaio.encontrar().await;
    assert!(matches!(
        descarregar(&update, MAXIMO).await,
        Err(Recusa::Plugin(Error::MissingSignedVersion))
    ));
}

#[tokio::test]
async fn o_endereco_do_pacote_nao_sai_do_servidor_fixado() {
    let ensaio = Ensaio::novo().await;
    let outro = ServidorDeTeste::novo(Comportamento::Responde(http("200 OK", PACOTE))).await;
    let assinatura = assinar(&ensaio.chave, PACOTE, Some("1.3.0"));
    for url in [
        format!("https://{}/pacote", outro.morada),
        format!("http://{}/pacote", outro.morada),
    ] {
        let mut manifesto = ensaio.manifesto("1.3.0", &assinatura);
        manifesto["url"] = url.clone().into();
        ensaio.servir(
            http("200 OK", manifesto.to_string().as_bytes()),
            vec![],
            false,
        );
        let update = ensaio.encontrar().await;
        assert!(descarregar(&update, MAXIMO).await.is_err(), "{url}");
    }
    let desvio = format!(
        "HTTP/1.1 302 Found\r\nLocation: https://{}/pacote\r\nContent-Length: 0\r\n\r\n",
        outro.morada
    );
    ensaio.anunciar("1.3.0", &assinatura);
    let update = ensaio.encontrar().await;
    ensaio.servir(vec![], desvio.into_bytes(), false);
    assert!(descarregar(&update, MAXIMO).await.is_err());
    assert_eq!(outro.recebido(), "");
}

#[tokio::test]
async fn url_relativo_ou_manifesto_incompleto_e_recusado() {
    let ensaio = Ensaio::novo().await;
    let assinatura = assinar(&ensaio.chave, PACOTE, Some("1.3.0"));
    let mut relativo = ensaio.manifesto("1.3.0", &assinatura);
    relativo["url"] = FICHEIRO.into();
    let mut sem_assinatura = ensaio.manifesto("1.3.0", &assinatura);
    sem_assinatura["signature"] = Value::Null;
    for manifesto in [relativo, sem_assinatura] {
        ensaio.servir(
            http("200 OK", manifesto.to_string().as_bytes()),
            vec![],
            false,
        );
        let erro = ensaio.procurar().await.err();
        println!("{erro:?}");
        assert!(matches!(
            erro,
            Some(Recusa::Plugin(Error::Serialization(_)))
        ));
    }
}

#[tokio::test]
async fn o_plugin_nao_limita_o_tamanho_e_nos_sim() {
    let ensaio = Ensaio::novo().await;
    let enorme = vec![7; 20_000_000];
    ensaio.anunciar("1.3.0", &assinar(&ensaio.chave, &enorme, Some("1.3.0")));
    let update = ensaio.encontrar().await;
    ensaio.servir(vec![], http("200 OK", &enorme), false);
    let tudo = update.download(|_, _| {}, || {}).await;
    assert_eq!(tudo.expect("o plugin aceita tudo").len(), enorme.len());
    assert!(matches!(
        descarregar(&update, MAXIMO).await,
        Err(Recusa::Grande)
    ));
}

#[tokio::test]
async fn o_timeout_do_builder_nao_chega_a_descarga_e_o_read_timeout_sim() {
    let ensaio = Ensaio::novo().await;
    let parado = b"HTTP/1.1 200 OK\r\nContent-Length: 1000\r\n\r\nabc".to_vec();
    // Com 1 s no builder, mas 60 s sem dados.
    let folgado = preparar(
        &ensaio.app,
        &ensaio.servidor.ligacao(),
        Duration::from_secs(60),
    )
    .timeout(Duration::from_secs(1));
    let update = procurar(folgado).await.expect("procura").expect("nova");
    assert_eq!(update.timeout, None);
    let curto = ensaio.encontrar().await;
    ensaio.servir(vec![], parado, true);
    let espera = tokio::time::timeout(Duration::from_secs(4), descarregar(&update, MAXIMO));
    assert!(
        espera.await.is_err(),
        "ficou à espera apesar do timeout de 1 s"
    );

    let inicio = Instant::now();
    assert!(matches!(
        descarregar(&curto, MAXIMO).await,
        Err(Recusa::Plugin(Error::Reqwest(_)))
    ));
    assert!(inicio.elapsed() < Duration::from_secs(4));
}

/// Com as nossas capabilities verdadeiras, que continuam vazias.
#[test]
fn a_janela_nao_chega_aos_comandos_do_plugin() {
    let contexto: tauri::Context<MockRuntime> = tauri::generate_context!();
    let app = mock_builder()
        .plugin(tauri_plugin_updater::Builder::new().build())
        .build(contexto)
        .expect("aplicação");
    let janela = tauri::Manager::get_webview_window(&app, "principal").unwrap_or_else(|| {
        tauri::WebviewWindowBuilder::new(&app, "principal", Default::default())
            .build()
            .expect("janela")
    });
    for comando in ["check", "download", "install", "download_and_install"] {
        let resposta = tauri::test::get_ipc_response(
            &janela,
            tauri::webview::InvokeRequest {
                cmd: format!("plugin:updater|{comando}"),
                callback: tauri::ipc::CallbackFn(0),
                error: tauri::ipc::CallbackFn(1),
                url: if cfg!(windows) {
                    "http://tauri.localhost"
                } else {
                    "tauri://localhost"
                }
                .parse()
                .expect("url"),
                body: tauri::ipc::InvokeBody::default(),
                headers: Default::default(),
                invoke_key: tauri::test::INVOKE_KEY.to_string(),
            },
        );
        let erro = resposta.expect_err("recusado").to_string();
        println!("{comando}: {erro}");
        assert!(erro.contains("not allowed"), "{erro}");
    }
}
