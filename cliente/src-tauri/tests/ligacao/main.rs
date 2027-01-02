mod servidor;

use std::path::PathBuf;
use std::sync::atomic::{AtomicU32, Ordering};
use std::time::{Duration, Instant};

use gestpro_cliente::documentos::{
    Documentos, guardar_diagnostico, guardar_documentos_do_mes, guardar_exportacao,
    guardar_mapa_do_iva,
};
use gestpro_cliente::ligacao::{Documento, Falha, Ligacao, Limites, Pedido, Servidor};
use serde_json::{Value, json};
use servidor::{Comportamento, ServidorDeTeste, impressao, json as resposta, nova_chave};

/// Folgados, para uma máquina lenta não falhar os testes; os do tempo encurtam-nos.
const LIMITES: Limites = Limites {
    ligar: Duration::from_secs(5),
    pedido: Duration::from_secs(10),
    resposta: 2000,
};

/// Pasta própria de cada teste, apagada no fim.
struct Pasta(PathBuf);

impl Pasta {
    fn nova() -> Self {
        static N: AtomicU32 = AtomicU32::new(0);
        let n = N.fetch_add(1, Ordering::Relaxed);
        let nome = format!("gestpro-ligacao-{}-{n}", std::process::id());
        Self(std::env::temp_dir().join(nome))
    }
}

impl Drop for Pasta {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

fn pedido(valor: Value) -> Pedido {
    serde_json::from_value(valor).expect("pedido do contrato")
}

#[tokio::test]
async fn fala_com_o_servidor_do_certificado_fixado() {
    let pasta = Pasta::nova();
    let servidor = ServidorDeTeste::novo(resposta("201 Created", r#"{"ok":true}"#)).await;
    let cliente = Servidor::abrir(&pasta.0, LIMITES);
    cliente.definir(servidor.ligacao()).await.expect("ligação");

    let resposta = cliente
        .pedir(pedido(json!({
            "metodo": "POST", "caminho": "/sessao?de=ecr%C3%A3", "testemunho": "abc", "corpo": { "a": 1 }
        })))
        .await
        .expect("resposta");

    assert_eq!(
        serde_json::to_value(resposta).expect("json"),
        json!({ "estado": 201, "corpo": { "ok": true } })
    );
    let recebido = servidor.recebido();
    assert!(recebido.contains("POST /api/v1/sessao?de=ecr%C3%A3 HTTP/1.1\r\n"));
    assert!(recebido.contains("authorization: Bearer abc\r\n"));
    assert!(recebido.contains("content-type: application/json\r\n"));
    assert!(recebido.ends_with(r#"{"a":1}"#));
}

fn consulta() -> Pedido {
    pedido(json!({ "metodo": "GET", "caminho": "/sessao", "testemunho": "segredo" }))
}

#[tokio::test]
async fn recusa_outro_certificado_sem_enviar_nada() {
    for versao in rustls::ALL_VERSIONS {
        let pasta = Pasta::nova();
        let servidor = ServidorDeTeste::com_versoes(resposta("200 OK", "{}"), &[versao]).await;
        let cliente = Servidor::abrir(&pasta.0, LIMITES);
        cliente.definir(servidor.ligacao()).await.expect("ligação");
        cliente.pedir(consulta()).await.expect("certo");
        let antes = servidor.recebido();

        let outra = nova_chave();
        servidor.apresentar(&outra, &outra);

        assert_eq!(
            cliente.pedir(consulta()).await.err(),
            Some(Falha::CertificadoInesperado)
        );
        assert_eq!(servidor.recebido(), antes, "nada pode chegar ao servidor");
    }
}

#[tokio::test]
async fn recusa_o_certificado_fixado_sem_a_chave_privada() {
    for versao in rustls::ALL_VERSIONS {
        let pasta = Pasta::nova();
        let servidor = ServidorDeTeste::com_versoes(resposta("200 OK", "{}"), &[versao]).await;
        let cliente = Servidor::abrir(&pasta.0, LIMITES);
        cliente.definir(servidor.ligacao()).await.expect("ligação");
        let antes = servidor.recebido();

        servidor.apresentar(servidor.chave(), &nova_chave());

        assert_eq!(
            cliente.pedir(consulta()).await.err(),
            Some(Falha::CertificadoInesperado)
        );
        assert_eq!(servidor.recebido(), antes, "nada pode chegar ao servidor");
    }
}

#[tokio::test]
async fn so_define_a_ligacao_depois_de_confirmar_o_certificado() {
    let pasta = Pasta::nova();
    let servidor = ServidorDeTeste::novo(resposta("200 OK", "{}")).await;
    let cliente = Servidor::abrir(&pasta.0, LIMITES);
    let mut errada = servidor.ligacao();
    errada.impressao_digital = impressao(&nova_chave());

    assert_eq!(
        cliente.definir(errada).await,
        Err(Falha::CertificadoInesperado)
    );
    assert_eq!(cliente.obter(), None);
    assert_eq!(servidor.recebido(), "");

    cliente.definir(servidor.ligacao()).await.expect("ligação");
    assert_eq!(cliente.obter(), Some(servidor.ligacao()));
    assert!(servidor.recebido().starts_with("GET /api/v1/saude "));
}

#[tokio::test]
async fn sem_ligacao_definida_nao_ha_pedido() {
    let pasta = Pasta::nova();
    let cliente = Servidor::abrir(&pasta.0, LIMITES);

    assert_eq!(
        cliente.pedir(consulta()).await.err(),
        Some(Falha::SemLigacao)
    );
}

#[tokio::test]
async fn recusa_ligacoes_mal_escritas() {
    let pasta = Pasta::nova();
    let cliente = Servidor::abrir(&pasta.0, LIMITES);
    let boa = "a".repeat(64);
    for (endereco, impressao) in [
        ("http://127.0.0.1:1", boa.as_str()),
        ("127.0.0.1:1", &boa),
        ("", &boa),
        ("https://", &boa),
        ("https://eu@127.0.0.1:1", &boa),
        ("https://:segredo@127.0.0.1:1", &boa),
        ("https://127.0.0.1:1/api", &boa),
        ("https://127.0.0.1:1/?a", &boa),
        ("https://127.0.0.1:1/#a", &boa),
        ("https:\\\\127.0.0.1:1", &boa),
        ("https://127.0.0.1:1", ""),
        ("https://127.0.0.1:1", &boa[1..]),
        ("https://127.0.0.1:1", &"g".repeat(64)),
        ("https://127.0.0.1:1", &"é".repeat(32)),
        ("https://127.0.0.1:1", &format!("{boa}aa")),
    ] {
        let ligacao = Ligacao {
            endereco: endereco.to_owned(),
            impressao_digital: impressao.to_owned(),
        };
        assert_eq!(
            cliente.definir(ligacao).await,
            Err(Falha::LigacaoInvalida),
            "{endereco} {impressao}"
        );
    }
    assert_eq!(cliente.obter(), None);
}

#[tokio::test]
async fn arruma_a_ligacao_escrita_a_mao() {
    let pasta = Pasta::nova();
    let servidor = ServidorDeTeste::novo(resposta("200 OK", "{}")).await;
    let cliente = Servidor::abrir(&pasta.0, LIMITES);
    let certa = servidor.ligacao();
    let pares: Vec<&str> = (0..32)
        .map(|i| &certa.impressao_digital[2 * i..2 * i + 2])
        .collect();

    cliente
        .definir(Ligacao {
            endereco: format!(" {}/ ", certa.endereco.replace("https", "HTTPS")),
            impressao_digital: format!(" {}\n", pares.join(": ").to_uppercase()),
        })
        .await
        .expect("ligação");

    assert_eq!(cliente.obter(), Some(certa));
}

#[tokio::test]
async fn recusa_o_que_sai_da_api_sem_enviar_nada() {
    let pasta = Pasta::nova();
    let servidor = ServidorDeTeste::novo(resposta("200 OK", "{}")).await;
    let cliente = Servidor::abrir(&pasta.0, LIMITES);
    cliente.definir(servidor.ligacao()).await.expect("ligação");
    let antes = servidor.recebido();

    for caminho in [
        "",
        "sessao",
        "/../../admin",
        "/a/../sessao",
        "/./sessao",
        "/..",
        "/%2e%2e/admin",
        "/%2E./admin",
        "/a%2f..%2fadmin",
        "/%252e%252e/admin",
        "/%5c..%5cadmin",
        "/..;/admin",
        "/..%3b/admin",
        "/\\..\\admin",
        "/.\t./admin",
        "/%00",
        "/%0d%0aX: y",
        "/%7f",
        "/%zz",
        "/%+f",
        "/a%",
        "//outro.servidor/api/v1/sessao",
        "https://outro.servidor/api/v1/sessao",
        "@outro.servidor/",
        ":1@outro.servidor/",
        ".outro.servidor/",
        "/sessao#a",
        "/sessao?a#b",
        "/ses sao",
        "/sessao\r\nX: y",
    ] {
        let resultado = cliente
            .pedir(pedido(json!({ "metodo": "GET", "caminho": caminho })))
            .await;
        assert_eq!(resultado.err(), Some(Falha::PedidoRecusado), "{caminho:?}");
    }
    for metodo in [
        "", "get", "PATCH", "HEAD", "CONNECT", "TRACE", "OPTIONS", "GET /x",
    ] {
        let resultado = cliente
            .pedir(pedido(json!({ "metodo": metodo, "caminho": "/sessao" })))
            .await;
        assert_eq!(resultado.err(), Some(Falha::PedidoRecusado), "{metodo:?}");
    }
    let resultado = cliente
        .pedir(pedido(json!({
            "metodo": "GET", "caminho": "/sessao", "testemunho": "a\r\nX: y"
        })))
        .await;
    assert_eq!(resultado.err(), Some(Falha::PedidoRecusado));
    assert_eq!(servidor.recebido(), antes);
}

#[tokio::test]
async fn deixa_passar_os_caminhos_e_metodos_da_api() {
    let pasta = Pasta::nova();
    let servidor = ServidorDeTeste::novo(resposta("200 OK", "{}")).await;
    let cliente = Servidor::abrir(&pasta.0, LIMITES);
    cliente.definir(servidor.ligacao()).await.expect("ligação");

    for (metodo, caminho, linha) in [
        ("GET", "/modulos", "GET /api/v1/modulos "),
        (
            "PUT",
            "/modulos/VENDAS_POS/ligacao",
            "PUT /api/v1/modulos/VENDAS_POS/ligacao ",
        ),
        (
            "DELETE",
            "/clientes/Jo%C3%A3o%20S.",
            "DELETE /api/v1/clientes/Jo%C3%A3o%20S. ",
        ),
        (
            "POST",
            "/x?nome=d'Ajuda&em=../%2F",
            "POST /api/v1/x?nome=d%27Ajuda&em=../%2F ",
        ),
    ] {
        let resultado = cliente
            .pedir(pedido(json!({ "metodo": metodo, "caminho": caminho })))
            .await;
        assert_eq!(resultado.err(), None, "{caminho}");
        assert!(servidor.recebido().contains(linha), "{linha}");
    }
}

/// O que o cliente devolve quando o servidor certo se comporta assim.
async fn consultar(comportamento: Comportamento) -> Result<Value, Falha> {
    consultar_com(LIMITES, comportamento).await
}

async fn consultar_com(limites: Limites, comportamento: Comportamento) -> Result<Value, Falha> {
    let pasta = Pasta::nova();
    let servidor = ServidorDeTeste::novo(comportamento).await;
    let cliente = Servidor::abrir(&pasta.0, limites);
    cliente.definir(servidor.ligacao()).await.expect("ligação");
    // Sem isto, perder um limite pendurava os testes em vez de os falhar.
    let resposta = tokio::time::timeout(limites.pedido * 2, cliente.pedir(consulta()))
        .await
        .expect("o cliente tem de desistir sozinho")?;
    Ok(serde_json::to_value(resposta).expect("json"))
}

fn em_bruto(resposta: &str) -> Comportamento {
    Comportamento::Responde(resposta.as_bytes().to_vec())
}

#[tokio::test]
async fn devolve_as_recusas_do_servidor_e_os_corpos_vazios() {
    assert_eq!(
        consultar(resposta(
            "401 Unauthorized",
            r#"{"codigo":"SESSAO_INVALIDA"}"#
        ))
        .await,
        Ok(json!({ "estado": 401, "corpo": { "codigo": "SESSAO_INVALIDA" } }))
    );
    assert_eq!(
        consultar(em_bruto("HTTP/1.1 204 No Content\r\n\r\n")).await,
        Ok(json!({ "estado": 204, "corpo": null }))
    );
}

#[tokio::test]
async fn nao_segue_redireccionamentos() {
    let destino = ServidorDeTeste::novo(resposta("200 OK", "{}")).await;
    let desvio = format!(
        "HTTP/1.1 307 Temporary Redirect\r\nLocation: https://{}/api/v1/sessao\r\nContent-Length: 0\r\n\r\n",
        destino.morada
    );

    assert_eq!(
        consultar(em_bruto(&desvio)).await,
        Ok(json!({ "estado": 307, "corpo": null }))
    );
    assert_eq!(destino.ligacoes(), 0);
}

#[tokio::test]
async fn recusa_corpos_que_nao_sao_json() {
    for corpo in ["<html></html>", "{", "{} {}", "\u{0}"] {
        assert_eq!(
            consultar(resposta("200 OK", corpo)).await,
            Err(Falha::RespostaInvalida),
            "{corpo}"
        );
    }
}

#[tokio::test]
async fn aceita_ate_ao_limite_e_recusa_um_byte_a_mais() {
    let no_limite = format!("\"{}\"", "a".repeat(LIMITES.resposta - 2));
    let acima = format!("\"{}\"", "a".repeat(LIMITES.resposta - 1));

    assert!(consultar(resposta("200 OK", &no_limite)).await.is_ok());
    assert_eq!(
        consultar(resposta("200 OK", &acima)).await,
        Err(Falha::RespostaInvalida)
    );
}

#[tokio::test]
async fn deixa_de_ler_uma_resposta_sem_fim() {
    let inicio = Instant::now();
    assert_eq!(
        consultar(Comportamento::SemFim).await,
        Err(Falha::RespostaInvalida)
    );
    assert!(inicio.elapsed() < LIMITES.pedido, "parou pelo tamanho");
}

#[tokio::test]
async fn desiste_de_um_servidor_que_nao_responde() {
    let limites = Limites {
        pedido: Duration::from_secs(1),
        ..LIMITES
    };
    for comportamento in [
        Comportamento::Cala,
        // O corpo fica a meio.
        em_bruto("HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\n{}"),
    ] {
        assert_eq!(
            consultar_com(limites, comportamento).await,
            Err(Falha::ServidorInacessivel)
        );
    }
}

#[tokio::test]
async fn servidor_em_baixo_ou_que_nao_fala_tls() {
    let pasta = Pasta::nova();
    let cliente = Servidor::abrir(
        &pasta.0,
        Limites {
            ligar: Duration::from_millis(500),
            ..LIMITES
        },
    );
    let porto = tokio::net::TcpListener::bind("127.0.0.1:0")
        .await
        .expect("porto");
    let ligacao = Ligacao {
        endereco: format!("https://{}", porto.local_addr().expect("morada")),
        impressao_digital: "a".repeat(64),
    };

    // Aceita a ligação TCP e nunca responde ao TLS.
    let inicio = Instant::now();
    assert_eq!(
        cliente.definir(ligacao.clone()).await,
        Err(Falha::ServidorInacessivel)
    );
    assert!(inicio.elapsed() < LIMITES.pedido, "conta o limite de ligar");

    drop(porto);
    assert_eq!(
        cliente.definir(ligacao).await,
        Err(Falha::ServidorInacessivel)
    );
}

#[tokio::test]
async fn nao_usa_o_proxy_do_sistema() {
    let proxy = tokio::net::TcpListener::bind("127.0.0.1:0")
        .await
        .expect("porto");
    let morada = format!("http://{}", proxy.local_addr().expect("morada"));

    // As variáveis só se podem mudar noutro processo: repete-se nele o primeiro teste.
    let filho = tokio::process::Command::new(std::env::current_exe().expect("teste"))
        .args(["--exact", "fala_com_o_servidor_do_certificado_fixado"])
        .envs(["HTTPS_PROXY", "https_proxy", "ALL_PROXY", "all_proxy"].map(|v| (v, &morada)))
        .env_remove("NO_PROXY")
        .env_remove("no_proxy")
        .kill_on_drop(true)
        .stdout(std::process::Stdio::piped())
        .stderr(std::process::Stdio::null())
        .spawn()
        .expect("processo");

    tokio::select! {
        saida = filho.wait_with_output() => {
            let saida = String::from_utf8_lossy(&saida.expect("saída").stdout).into_owned();
            assert!(saida.contains("1 passed"), "o teste repetido tem de existir e passar: {saida}");
        }
        _ = proxy.accept() => panic!("o pedido foi ao proxy"),
    }
}

#[test]
fn os_limites_e_as_falhas_sao_os_do_contrato() {
    assert_eq!(Limites::CONTRATO.ligar, Duration::from_secs(5));
    assert_eq!(Limites::CONTRATO.pedido, Duration::from_secs(30));
    assert_eq!(Limites::CONTRATO.resposta, 10_000_000);
    for (falha, codigo) in [
        (Falha::SemLigacao, "SEM_LIGACAO"),
        (Falha::LigacaoInvalida, "LIGACAO_INVALIDA"),
        (Falha::ServidorInacessivel, "SERVIDOR_INACESSIVEL"),
        (Falha::CertificadoInesperado, "CERTIFICADO_INESPERADO"),
        (Falha::RespostaInvalida, "RESPOSTA_INVALIDA"),
        (Falha::PedidoRecusado, "PEDIDO_RECUSADO"),
        (Falha::DocumentoNaoAberto, "DOCUMENTO_NAO_ABERTO"),
        (Falha::LigacaoNaoGuardada, "LIGACAO_NAO_GUARDADA"),
        (Falha::PostoNaoGuardado, "POSTO_NAO_GUARDADO"),
        (Falha::DocumentoNaoGuardado, "DOCUMENTO_NAO_GUARDADO"),
    ] {
        assert_eq!(
            serde_json::to_value(falha).expect("json"),
            json!({ "codigo": codigo })
        );
    }
}

#[tokio::test]
async fn a_ligacao_sobrevive_ao_fecho_e_o_testemunho_nao() {
    let pasta = Pasta::nova();
    let servidor = ServidorDeTeste::novo(resposta("200 OK", "{}")).await;
    let cliente = Servidor::abrir(&pasta.0, LIMITES);
    cliente.definir(servidor.ligacao()).await.expect("ligação");
    cliente.pedir(consulta()).await.expect("resposta");
    drop(cliente);

    let reaberto = Servidor::abrir(&pasta.0, LIMITES);
    assert_eq!(reaberto.obter(), Some(servidor.ligacao()));
    reaberto.pedir(consulta()).await.expect("resposta");

    let ficheiros: Vec<_> = std::fs::read_dir(&pasta.0)
        .expect("pasta")
        .map(|f| f.expect("ficheiro").path())
        .collect();
    assert_eq!(ficheiros, [pasta.0.join("ligacao.json")]);
    let guardado: Value =
        serde_json::from_slice(&std::fs::read(&ficheiros[0]).expect("conteúdo")).expect("json");
    let Ligacao {
        endereco,
        impressao_digital,
    } = servidor.ligacao();
    assert_eq!(
        guardado,
        json!({ "endereco": endereco, "impressaoDigital": impressao_digital, "posto": segredos(&servidor)[0] })
    );
}

#[tokio::test]
async fn uma_ligacao_recusada_deixa_a_anterior() {
    let pasta = Pasta::nova();
    let servidor = ServidorDeTeste::novo(resposta("200 OK", "{}")).await;
    let cliente = Servidor::abrir(&pasta.0, LIMITES);
    cliente.definir(servidor.ligacao()).await.expect("ligação");
    let mut errada = servidor.ligacao();
    errada.impressao_digital = impressao(&nova_chave());

    cliente.definir(errada).await.expect_err("recusada");

    assert_eq!(cliente.obter(), Some(servidor.ligacao()));
    assert_eq!(
        Servidor::abrir(&pasta.0, LIMITES).obter(),
        Some(servidor.ligacao())
    );
}

#[tokio::test]
async fn um_ficheiro_estragado_vale_como_nenhum_e_volta_a_definir_se() {
    let servidor = ServidorDeTeste::novo(resposta("200 OK", "{}")).await;
    let Ligacao {
        endereco,
        impressao_digital,
    } = servidor.ligacao();
    let em_http = endereco.replace("https", "http");
    for conteudo in [
        String::new(),
        "{\"endereco\":".to_owned(),
        json!({ "endereco": endereco }).to_string(),
        json!({ "endereco": endereco, "impressaoDigital": "" }).to_string(),
        json!({ "endereco": em_http, "impressaoDigital": impressao_digital, "posto": "a" })
            .to_string(),
        // Um segredo cortado: o servidor recusava-o sempre, e definir a ligação mantinha-o.
        json!({ "endereco": endereco, "impressaoDigital": impressao_digital, "posto": "a" })
            .to_string(),
        // Sem o segredo do Posto não serve para nada.
        json!({ "endereco": endereco, "impressaoDigital": impressao_digital }).to_string(),
    ] {
        let pasta = Pasta::nova();
        std::fs::create_dir_all(&pasta.0).expect("pasta");
        std::fs::write(pasta.0.join("ligacao.json"), &conteudo).expect("ficheiro");
        let cliente = Servidor::abrir(&pasta.0, LIMITES);

        assert_eq!(cliente.obter(), None, "{conteudo}");
        assert_eq!(
            cliente.pedir(consulta()).await.err(),
            Some(Falha::SemLigacao)
        );
        cliente.definir(servidor.ligacao()).await.expect("ligação");
        assert_eq!(
            Servidor::abrir(&pasta.0, LIMITES).obter(),
            Some(servidor.ligacao())
        );
    }
}

#[tokio::test]
async fn se_nao_conseguir_guardar_a_mudanca_de_endereco_fica_a_anterior() {
    let pasta = Pasta::nova();
    let servidor = ServidorDeTeste::novo(resposta("200 OK", "{}")).await;
    let cliente = Servidor::abrir(&pasta.0, LIMITES);
    cliente.definir(servidor.ligacao()).await.expect("ligação");
    std::fs::remove_dir_all(&pasta.0).expect("limpeza");
    std::fs::write(&pasta.0, "não é uma pasta").expect("ficheiro");

    let mut outro_nome = servidor.ligacao();
    outro_nome.endereco = format!("https://localhost:{}", servidor.morada.port());
    let falha = cliente.definir(outro_nome).await;
    assert_eq!(falha, Err(Falha::LigacaoNaoGuardada));
    assert_eq!(cliente.obter(), Some(servidor.ligacao()));
    std::fs::remove_file(&pasta.0).expect("limpeza");
}

#[tokio::test]
async fn um_pdf_chega_inteiro_e_o_resto_nao_passa_por_pdf() {
    let casos = [
        (
            com_tipo("200 OK", "application/pdf", "%PDF-1.7"),
            Ok(Some("%PDF-1.7")),
        ),
        (
            com_tipo("200 OK", "application/json", "{}"),
            Err(Falha::RespostaInvalida),
        ),
        (
            com_tipo("200 OK", "application/zip", "PK"),
            Err(Falha::RespostaInvalida),
        ),
        (
            com_tipo("404 Not Found", "application/problem+json", "{}"),
            Ok(None),
        ),
    ];
    for (comportamento, esperado) in casos {
        let teste = ServidorDeTeste::novo(comportamento).await;
        let pasta = Pasta::nova();
        let servidor = Servidor::abrir(&pasta.0, Limites::CONTRATO);
        servidor.definir(teste.ligacao()).await.expect("ligação");
        let obtido = servidor
            .pedir_ficheiro(
                "/faturas/1/pdf".to_owned(),
                "segredo".to_owned(),
                "application/pdf",
            )
            .await
            .map(|d| match d {
                Documento::Ficheiro(bytes) => Some(String::from_utf8(bytes).expect("texto")),
                Documento::Recusado(r) => {
                    assert_eq!(r.estado, 404);
                    None
                }
            });
        assert_eq!(obtido, esperado.map(|p| p.map(str::to_owned)));
        assert!(
            teste
                .recebido()
                .to_lowercase()
                .contains("authorization: bearer segredo")
        );
    }
}

#[test]
fn os_documentos_recebidos_desaparecem_no_arranque_seguinte() {
    let pasta = Pasta::nova();
    let documentos = Documentos::abrir(&pasta.0);
    let um = documentos.gravar(b"um").expect("gravar");
    let dois = documentos.gravar(b"dois").expect("gravar");
    assert_ne!(um, dois);
    assert_eq!(std::fs::read(&um).expect("ler"), b"um");
    drop(Documentos::abrir(&pasta.0));
    assert!(!um.exists() && !dois.exists());
}

fn com_tipo(estado: &str, tipo: &str, corpo: &str) -> Comportamento {
    em_bruto(&format!(
        "HTTP/1.1 {estado}\r\nContent-Type: {tipo}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{corpo}",
        corpo.len()
    ))
}

const ZIP: &str = "PK\u{3}\u{4}o-pacote-inteiro";

/// Pede o diagnóstico a um servidor que responde assim, para a pasta dada.
async fn diagnostico(
    comportamento: Comportamento,
    pasta: Option<PathBuf>,
) -> (Result<Value, Falha>, String) {
    let teste = ServidorDeTeste::novo(comportamento).await;
    let propria = Pasta::nova();
    let cliente = Servidor::abrir(&propria.0, LIMITES);
    cliente.definir(teste.ligacao()).await.expect("ligação");
    let obtido = guardar_diagnostico(&cliente, pasta, "segredo".to_owned())
        .await
        .map(|r| serde_json::to_value(r).expect("json"));
    (obtido, teste.recebido())
}

fn transferencias() -> Pasta {
    let pasta = Pasta::nova();
    std::fs::create_dir_all(&pasta.0).expect("pasta");
    pasta
}

fn ficheiros(pasta: &Pasta) -> Vec<PathBuf> {
    std::fs::read_dir(&pasta.0)
        .expect("ler")
        .map(|f| f.expect("entrada").path())
        .collect()
}

#[tokio::test]
async fn o_diagnostico_fica_inteiro_num_ficheiro_novo() {
    let pasta = transferencias();
    let (obtido, recebido) = diagnostico(
        com_tipo("200 OK", "application/zip", ZIP),
        Some(pasta.0.clone()),
    )
    .await;
    let [ficheiro] = &ficheiros(&pasta)[..] else {
        panic!("um ficheiro");
    };
    assert_eq!(
        obtido,
        Ok(json!({ "estado": 200, "corpo": { "ficheiro": ficheiro.to_str().expect("texto") } }))
    );
    assert_eq!(std::fs::read(ficheiro).expect("ler"), ZIP.as_bytes());
    let nome = ficheiro.file_name().expect("nome").to_string_lossy();
    let segundos = nome
        .strip_prefix("gestpro-diagnostico-")
        .and_then(|n| n.strip_suffix(".zip"))
        .expect("nome do contrato");
    assert!(segundos.parse::<u64>().is_ok());
    assert!(recebido.contains("GET /api/v1/diagnostico HTTP/1.1\r\n"));
    assert!(recebido.contains("authorization: Bearer segredo\r\n"));
}

#[tokio::test]
async fn a_recusa_do_diagnostico_volta_como_veio_e_nada_se_grava() {
    let pasta = transferencias();
    let (obtido, _) = diagnostico(
        com_tipo("403 Forbidden", "application/problem+json", "{}"),
        Some(pasta.0.clone()),
    )
    .await;
    assert_eq!(obtido, Ok(json!({ "estado": 403, "corpo": {} })));
    assert!(ficheiros(&pasta).is_empty());
}

#[tokio::test]
async fn outro_tipo_nao_passa_por_diagnostico() {
    for tipo in ["application/pdf", "application/json"] {
        let pasta = transferencias();
        let (obtido, _) = diagnostico(com_tipo("200 OK", tipo, "{}"), Some(pasta.0.clone())).await;
        assert_eq!(obtido, Err(Falha::RespostaInvalida));
        assert!(ficheiros(&pasta).is_empty());
    }
}

#[tokio::test]
async fn um_ficheiro_que_ja_existe_nao_e_tocado() {
    let pasta = transferencias();
    let agora = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .expect("relógio")
        .as_secs();
    // O nome leva o segundo: ocupam-se os dos próximos, para o pedido cair num deles.
    for segundo in agora..agora + 60 {
        let ficheiro = pasta.0.join(format!("gestpro-diagnostico-{segundo}.zip"));
        std::fs::write(ficheiro, b"antigo").expect("gravar");
    }
    let (obtido, _) = diagnostico(
        com_tipo("200 OK", "application/zip", ZIP),
        Some(pasta.0.clone()),
    )
    .await;
    assert_eq!(obtido, Err(Falha::DocumentoNaoGuardado));
    let todos = ficheiros(&pasta);
    assert_eq!(todos.len(), 60);
    for ficheiro in todos {
        assert_eq!(std::fs::read(ficheiro).expect("ler"), b"antigo");
    }
}

#[tokio::test]
async fn sem_pasta_onde_gravar_diz_o_codigo_novo() {
    let inexistente = Pasta::nova();
    for pasta in [None, Some(inexistente.0.clone())] {
        let (obtido, _) = diagnostico(com_tipo("200 OK", "application/zip", ZIP), pasta).await;
        assert_eq!(obtido, Err(Falha::DocumentoNaoGuardado));
    }
    assert!(!inexistente.0.exists());
}

async fn exportar(
    limites: Limites,
    comportamento: Comportamento,
    pasta: &Pasta,
) -> Result<Value, Falha> {
    let teste = ServidorDeTeste::novo(comportamento).await;
    let propria = Pasta::nova();
    let cliente = Servidor::abrir(&propria.0, limites);
    cliente.definir(teste.ligacao()).await.expect("ligação");
    let pedido = guardar_exportacao(&cliente, Some(pasta.0.clone()), "segredo".to_owned());
    let resposta = tokio::time::timeout(Duration::from_secs(20), pedido)
        .await
        .expect("o cliente tem de desistir sozinho")?;
    assert!(
        teste
            .recebido()
            .contains("GET /api/v1/exportacao HTTP/1.1\r\n")
    );
    Ok(serde_json::to_value(resposta).expect("json"))
}

/// Muito maior do que o limite das outras respostas, e em pedaços, como o servidor a envia.
#[tokio::test]
async fn a_exportacao_passa_do_limite_das_respostas_e_fica_inteira() {
    let pasta = transferencias();
    let pedaco = "x".repeat(0x1_0000);
    let mut resposta = String::from(
        "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nTransfer-Encoding: chunked\r\n\r\n",
    );
    for _ in 0..50 {
        resposta.push_str(&format!("10000\r\n{pedaco}\r\n"));
    }
    resposta.push_str("0\r\n\r\n");
    let obtido = exportar(LIMITES, em_bruto(&resposta), &pasta).await;
    let [ficheiro] = &ficheiros(&pasta)[..] else {
        panic!("um ficheiro");
    };
    assert_eq!(
        obtido,
        Ok(json!({ "estado": 200, "corpo": { "ficheiro": ficheiro.to_str().expect("texto") } }))
    );
    assert_eq!(
        std::fs::read(ficheiro).expect("ler"),
        pedaco.repeat(50).as_bytes()
    );
    let nome = ficheiro.file_name().expect("nome").to_string_lossy();
    assert!(nome.starts_with("gestpro-exportacao-") && nome.ends_with(".zip"));
    // Tem dados pessoais.
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let modo = std::fs::metadata(ficheiro).expect("ficheiro").permissions();
        assert_eq!(modo.mode() & 0o777, 0o600);
    }
}

/// O servidor corta a ligação quando falha a meio. Um pacote cortado não pode parecer bom.
#[tokio::test]
async fn uma_exportacao_cortada_nao_deixa_nada() {
    let inicio = "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\n";
    for corpo in [
        "Transfer-Encoding: chunked\r\n\r\n4\r\nPK\u{3}\u{4}\r\n",
        "Content-Length: 100\r\n\r\nPK\u{3}\u{4}",
    ] {
        let pasta = transferencias();
        let obtido = exportar(LIMITES, em_bruto(&format!("{inicio}{corpo}")), &pasta).await;
        assert_eq!(obtido, Err(Falha::ServidorInacessivel));
        assert!(ficheiros(&pasta).is_empty());
    }
}

/// Pode demorar horas, desde que não pare: o limite é o do silêncio, e não o do pedido inteiro.
#[tokio::test]
async fn a_exportacao_so_desiste_se_o_servidor_se_calar() {
    let limites = Limites {
        pedido: Duration::from_secs(2),
        ..LIMITES
    };
    let inicio = b"HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Length: 8\r\n\r\n";
    let mut blocos = vec![inicio.to_vec()];
    blocos.extend((0..8).map(|_| b"x".to_vec()));
    let pasta = transferencias();
    let devagar = Comportamento::AosPoucos(blocos.clone(), Duration::from_millis(400));
    assert!(exportar(limites, devagar, &pasta).await.is_ok());
    assert_eq!(ficheiros(&pasta).len(), 1);

    let pasta = transferencias();
    blocos.truncate(2);
    blocos.push(b"x".to_vec());
    let calado = Comportamento::AosPoucos(blocos, Duration::from_millis(3000));
    assert_eq!(
        exportar(limites, calado, &pasta).await,
        Err(Falha::ServidorInacessivel)
    );
    assert!(ficheiros(&pasta).is_empty());
}

/// Um servidor bloqueado, ou um cabo que se soltou: ninguém fecha a ligação, e é o cliente que tem de desistir.
#[tokio::test]
async fn a_exportacao_desiste_de_um_servidor_calado_com_a_ligacao_aberta() {
    let limites = Limites {
        pedido: Duration::from_secs(1),
        ..LIMITES
    };
    let inicio = b"HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Length: 8\r\n\r\nPK";
    let pasta = transferencias();
    let calado = Comportamento::CalaAMeio(inicio.to_vec());
    let obtido =
        tokio::time::timeout(Duration::from_secs(10), exportar(limites, calado, &pasta)).await;
    assert_eq!(
        obtido.expect("desiste a tempo"),
        Err(Falha::ServidorInacessivel)
    );
    assert!(ficheiros(&pasta).is_empty());
}

/// Quem abrir a pasta a meio tem de ver que ainda não está inteiro.
#[tokio::test]
async fn a_meio_o_ficheiro_chama_se_parte() {
    let inicio = b"HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Length: 2\r\n\r\nP";
    let pasta = transferencias();
    let blocos = vec![inicio.to_vec(), b"K".to_vec()];
    let devagar = Comportamento::AosPoucos(blocos, Duration::from_millis(1000));
    let a_meio = async {
        loop {
            if let [um] = &ficheiros(&pasta)[..] {
                break um.clone();
            }
            tokio::time::sleep(Duration::from_millis(20)).await;
        }
    };
    let (obtido, a_meio) = tokio::join!(exportar(LIMITES, devagar, &pasta), a_meio);
    assert!(obtido.is_ok());
    let [inteiro] = &ficheiros(&pasta)[..] else {
        panic!("um ficheiro");
    };
    assert!(inteiro.to_string_lossy().ends_with(".zip"));
    assert_eq!(
        a_meio.to_string_lossy(),
        format!("{}.parte", inteiro.display())
    );
}

#[tokio::test]
async fn os_documentos_do_mes_pedem_so_um_mes() {
    let teste = ServidorDeTeste::novo(com_tipo("200 OK", "text/csv;charset=UTF-8", "a;b")).await;
    let propria = Pasta::nova();
    let cliente = Servidor::abrir(&propria.0, LIMITES);
    cliente.definir(teste.ligacao()).await.expect("ligação");
    let pasta = transferencias();
    for mau in [
        "",
        "2027-1",
        "2027-01&a=b",
        "2027/01",
        "abcd-ef",
        "２027-01",
    ] {
        let obtido = guardar_documentos_do_mes(
            &cliente,
            Some(pasta.0.clone()),
            "segredo".to_owned(),
            mau.to_owned(),
        );
        assert_eq!(obtido.await.err(), Some(Falha::PedidoRecusado), "{mau}");
    }
    assert!(!teste.recebido().contains("documentos-do-mes"));
    guardar_documentos_do_mes(
        &cliente,
        Some(pasta.0.clone()),
        "segredo".to_owned(),
        "2027-01".to_owned(),
    )
    .await
    .expect("resposta");
    assert!(
        teste
            .recebido()
            .contains("GET /api/v1/faturacao/documentos-do-mes/csv?mes=2027-01 HTTP/1.1\r\n")
    );
    let [ficheiro] = &ficheiros(&pasta)[..] else {
        panic!("um ficheiro");
    };
    let nome = ficheiro.file_name().expect("nome").to_string_lossy();
    assert!(nome.starts_with("gestpro-documentos-2027-01-nao-oficial-") && nome.ends_with(".csv"));
}

#[tokio::test]
async fn o_mapa_do_iva_pede_so_um_mes() {
    let teste = ServidorDeTeste::novo(com_tipo("200 OK", "text/csv;charset=UTF-8", "a;b")).await;
    let propria = Pasta::nova();
    let cliente = Servidor::abrir(&propria.0, LIMITES);
    cliente.definir(teste.ligacao()).await.expect("ligação");
    let pasta = transferencias();
    let guardar = |mes: &str| {
        let pasta = Some(pasta.0.clone());
        guardar_mapa_do_iva(&cliente, pasta, "segredo".to_owned(), mes.to_owned())
    };
    for mau in ["", "2027-1", "2027-01/x", "../../..", "2027/01", "abcd-ef"] {
        assert_eq!(
            guardar(mau).await.err(),
            Some(Falha::PedidoRecusado),
            "{mau}"
        );
    }
    assert!(!teste.recebido().contains("periodos"));
    let resposta = guardar("2027-01").await.expect("resposta");
    let recebido = teste.recebido();
    assert!(
        recebido.contains("GET /api/v1/contabilidade/periodos/2027-01/iva/mapa HTTP/1.1\r\n"),
        "{recebido}"
    );
    let [ficheiro] = &ficheiros(&pasta)[..] else {
        panic!("um ficheiro");
    };
    assert_eq!(
        serde_json::to_value(resposta).expect("json"),
        json!({ "estado": 200, "corpo": { "ficheiro": ficheiro.to_str().expect("texto") } })
    );
    assert_eq!(std::fs::read(ficheiro).expect("ler"), b"a;b");
    let nome = ficheiro.file_name().expect("nome").to_string_lossy();
    assert!(nome.starts_with("gestpro-iva-2027-01-") && nome.ends_with(".csv"));
}

#[tokio::test]
async fn um_mapa_do_iva_cortado_nao_deixa_nada() {
    let cortado = "HTTP/1.1 200 OK\r\nContent-Type: text/csv\r\nContent-Length: 100\r\n\r\na;b";
    let teste = ServidorDeTeste::novo(em_bruto(cortado)).await;
    let propria = Pasta::nova();
    let cliente = Servidor::abrir(&propria.0, LIMITES);
    cliente.definir(teste.ligacao()).await.expect("ligação");
    let pasta = transferencias();
    let obtido = guardar_mapa_do_iva(
        &cliente,
        Some(pasta.0.clone()),
        "segredo".to_owned(),
        "2027-01".to_owned(),
    );
    assert_eq!(obtido.await.err(), Some(Falha::ServidorInacessivel));
    assert!(ficheiros(&pasta).is_empty());
}

/// O segredo do Posto de cada pedido que chegou, por ordem. Um pedido sem ele falha o teste.
fn segredos(servidor: &ServidorDeTeste) -> Vec<String> {
    let recebido = servidor.recebido();
    let vistos: Vec<String> = recebido
        .lines()
        .filter_map(|l| l.strip_prefix("x-gestpro-posto: "))
        .map(str::to_owned)
        .collect();
    assert_eq!(vistos.len(), recebido.matches(" HTTP/1.1\r\n").count());
    vistos
}

fn emparelhar() -> Pedido {
    pedido(
        json!({ "metodo": "POST", "caminho": "/postos", "corpo": { "codigo": "ABCD-EFGH", "nome": "Balcão" } }),
    )
}

#[tokio::test]
async fn o_segredo_do_posto_vai_em_todos_os_pedidos_e_nunca_chega_a_interface() {
    let pasta = Pasta::nova();
    let servidor = ServidorDeTeste::novo(resposta("201 Created", "{}")).await;
    let cliente = Servidor::abrir(&pasta.0, LIMITES);
    cliente.definir(servidor.ligacao()).await.expect("ligação");
    let entregue = cliente.pedir(emparelhar()).await.expect("resposta");
    let (caminho, testemunho) = ("/faturas/1/pdf".to_owned(), "abc".to_owned());
    let pdf = cliente.pedir_ficheiro(caminho, testemunho, "application/pdf");
    pdf.await.expect("resposta");
    let reaberto = Servidor::abrir(&pasta.0, LIMITES);
    reaberto.pedir(consulta()).await.expect("resposta");

    let vistos = segredos(&servidor);
    let segredo = &vistos[0];
    assert_eq!(vistos, vec![segredo.clone(); 4]);
    assert_eq!(segredo.len(), 43);
    let em_base64url = |b: u8| b.is_ascii_alphanumeric() || b == b'-' || b == b'_';
    assert!(segredo.bytes().all(em_base64url), "alfabeto");
    let entregue = serde_json::to_string(&entregue).expect("json");
    let ligacao = serde_json::to_string(&cliente.obter()).expect("json");
    assert!(!entregue.contains(segredo) && !ligacao.contains(segredo));
}

/// A resposta perde-se depois de o servidor ter feito tudo: o Posto já tem o segredo com que ficou registado.
#[tokio::test]
async fn uma_resposta_perdida_nao_tranca_ninguem_fora() {
    for caminho in ["/postos", "/arranque/administrador", "/recuperacao"] {
        let pasta = Pasta::nova();
        let servidor = ServidorDeTeste::novo(Comportamento::CortaMenosASessao).await;
        let cliente = Servidor::abrir(&pasta.0, LIMITES);
        cliente.definir(servidor.ligacao()).await.expect("ligação");
        let perdido =
            pedido(json!({ "metodo": "POST", "caminho": caminho, "corpo": { "codigo": "X" } }));
        let falha = cliente.pedir(perdido).await.err();
        assert_eq!(falha, Some(Falha::ServidorInacessivel), "{caminho}");
        drop(cliente);

        let reaberto = Servidor::abrir(&pasta.0, LIMITES);
        let entrada = pedido(json!({ "metodo": "POST", "caminho": "/sessao", "corpo": {} }));
        let entrou = reaberto.pedir(entrada).await.expect("resposta");
        assert_eq!(entrou.estado, 201);
        let vistos = segredos(&servidor);
        assert_eq!(vistos.len(), 3);
        assert_eq!(vistos[1], vistos[2], "{caminho}");
    }
}

/// Uma pasta onde não se consegue escrever, como num disco cheio.
#[tokio::test]
async fn se_nao_conseguir_guardar_o_segredo_nada_sai() {
    let pasta = Pasta::nova();
    std::fs::write(&pasta.0, "não é uma pasta").expect("ficheiro");
    let servidor = ServidorDeTeste::novo(resposta("201 Created", "{}")).await;
    let cliente = Servidor::abrir(&pasta.0, LIMITES);

    let falha = cliente.definir(servidor.ligacao()).await.err();
    assert_eq!(falha, Some(Falha::PostoNaoGuardado));
    let falha = cliente.pedir(emparelhar()).await.err();
    assert_eq!(falha, Some(Falha::SemLigacao));
    assert_eq!(servidor.ligacoes(), 0, "nenhum código se gasta");
    std::fs::remove_file(&pasta.0).expect("limpeza");

    // Com espaço outra vez, repete-se e segue.
    cliente.definir(servidor.ligacao()).await.expect("ligação");
    cliente.pedir(emparelhar()).await.expect("emparelhado");
}

#[cfg(unix)]
#[tokio::test]
async fn so_a_conta_do_utilizador_le_o_segredo() {
    use std::os::unix::fs::PermissionsExt;
    let pasta = Pasta::nova();
    std::fs::create_dir_all(&pasta.0).expect("pasta");
    // Um resto de outra escrita, que todos podiam ler.
    let resto = pasta.0.join("ligacao.novo");
    std::fs::write(&resto, "").expect("resto");
    std::fs::set_permissions(&resto, PermissionsExt::from_mode(0o644)).expect("permissões");
    let servidor = ServidorDeTeste::novo(resposta("201 Created", "{}")).await;
    let cliente = Servidor::abrir(&pasta.0, LIMITES);
    cliente.definir(servidor.ligacao()).await.expect("ligação");

    let ficheiro = pasta.0.join("ligacao.json");
    let conteudo = std::fs::read_to_string(&ficheiro).expect("conteúdo");
    assert!(conteudo.contains(&segredos(&servidor)[0]));
    let modo = std::fs::metadata(&ficheiro)
        .expect("ficheiro")
        .permissions();
    assert_eq!(modo.mode() & 0o777, 0o600);
}

#[tokio::test]
async fn um_servidor_com_outro_certificado_nunca_recebe_o_codigo_nem_o_segredo() {
    let pasta = Pasta::nova();
    let servidor = ServidorDeTeste::novo(resposta("201 Created", "{}")).await;
    let cliente = Servidor::abrir(&pasta.0, LIMITES);
    let mut errada = servidor.ligacao();
    errada.impressao_digital = impressao(&nova_chave());
    cliente
        .definir(errada)
        .await
        .expect_err("outro certificado");
    let falha = cliente.pedir(emparelhar()).await.err();
    assert_eq!(falha, Some(Falha::SemLigacao));
    assert_eq!(servidor.recebido(), "");

    cliente.definir(servidor.ligacao()).await.expect("ligação");
    let antes = servidor.recebido();
    let impostora = nova_chave();
    servidor.apresentar(&impostora, &impostora);
    for p in [emparelhar(), consulta()] {
        let falha = cliente.pedir(p).await.err();
        assert_eq!(falha, Some(Falha::CertificadoInesperado));
    }
    assert_eq!(servidor.recebido(), antes);
}

#[tokio::test]
async fn mudar_o_endereco_mantem_o_segredo_e_outro_servidor_recebe_um_novo() {
    let pasta = Pasta::nova();
    let servidor = ServidorDeTeste::novo(resposta("200 OK", "{}")).await;
    let cliente = Servidor::abrir(&pasta.0, LIMITES);
    cliente.definir(servidor.ligacao()).await.expect("ligação");
    let primeiro = segredos(&servidor)[0].clone();

    let mut outro_nome = servidor.ligacao();
    outro_nome.endereco = format!("https://localhost:{}", servidor.morada.port());
    cliente.definir(outro_nome).await.expect("ligação");
    // Uma impressão mal escrita não custa o segredo que já se tinha.
    let mut errada = servidor.ligacao();
    errada.impressao_digital = impressao(&nova_chave());
    cliente.definir(errada).await.expect_err("recusada");
    cliente.pedir(consulta()).await.expect("resposta");
    assert_eq!(segredos(&servidor), vec![primeiro.clone(); 3]);

    let outro = ServidorDeTeste::novo(resposta("200 OK", "{}")).await;
    cliente.definir(outro.ligacao()).await.expect("ligação");
    cliente.pedir(consulta()).await.expect("resposta");
    let segundo = segredos(&outro)[0].clone();
    assert_eq!(segredos(&outro), vec![segundo.clone(); 2]);
    assert_ne!(primeiro, segundo);
    let guardado = std::fs::read_to_string(pasta.0.join("ligacao.json")).expect("conteúdo");
    assert!(!guardado.contains(&primeiro) && guardado.contains(&segundo));
}

/// A segunda pode ter arrancado antes de a primeira indicar o servidor e emparelhar.
#[tokio::test]
async fn duas_janelas_da_aplicacao_ficam_com_o_mesmo_segredo() {
    let pasta = Pasta::nova();
    let servidor = ServidorDeTeste::novo(resposta("200 OK", "{}")).await;
    let primeira = Servidor::abrir(&pasta.0, LIMITES);
    let segunda = Servidor::abrir(&pasta.0, LIMITES);
    primeira.definir(servidor.ligacao()).await.expect("ligação");
    segunda.definir(servidor.ligacao()).await.expect("ligação");
    Servidor::abrir(&pasta.0, LIMITES)
        .pedir(consulta())
        .await
        .expect("resposta");
    let vistos = segredos(&servidor);
    assert_eq!(vistos, vec![vistos[0].clone(); 3]);
}

/// Podia haver um Emparelhamento a caminho.
#[tokio::test]
async fn o_segredo_nao_muda_por_o_servidor_nao_o_conhecer() {
    let pasta = Pasta::nova();
    let recusa = resposta("403 Forbidden", r#"{"codigo":"POSTO_NAO_EMPARELHADO"}"#);
    let servidor = ServidorDeTeste::novo(recusa).await;
    let cliente = Servidor::abrir(&pasta.0, LIMITES);
    cliente.definir(servidor.ligacao()).await.expect("ligação");
    cliente.pedir(consulta()).await.expect("resposta");
    cliente.pedir(emparelhar()).await.expect("resposta");
    let vistos = segredos(&servidor);
    assert_eq!(vistos, vec![vistos[0].clone(); 3]);
}

#[tokio::test]
async fn a_aprovacao_vai_so_no_seu_pedido() {
    let pasta = Pasta::nova();
    let servidor = ServidorDeTeste::novo(resposta("200 OK", "{}")).await;
    let cliente = Servidor::abrir(&pasta.0, LIMITES);
    cliente.definir(servidor.ligacao()).await.expect("ligação");
    let com = |utilizador: &str, pin: &str| {
        pedido(json!({
            "metodo": "POST", "caminho": "/pos/vendas/1/devolucoes",
            "aprovacao": { "utilizador": utilizador, "pin": pin }
        }))
    };

    cliente.pedir(com("ana", "7391")).await.expect("resposta");
    cliente.pedir(consulta()).await.expect("resposta");
    let recebido = servidor.recebido();
    assert_eq!(recebido.matches("x-gestpro-aprovador: ana\r\n").count(), 1);
    assert_eq!(recebido.matches("x-gestpro-aprovacao: 7391\r\n").count(), 1);

    for (utilizador, pin) in [("ana", "1\r\nX: y"), ("a\nb", "7391")] {
        let falha = cliente.pedir(com(utilizador, pin)).await.err();
        assert_eq!(falha, Some(Falha::PedidoRecusado));
    }
    assert_eq!(servidor.recebido(), recebido);
}
