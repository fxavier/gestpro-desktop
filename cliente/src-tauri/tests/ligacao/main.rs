mod servidor;

use std::path::PathBuf;
use std::sync::atomic::{AtomicU32, Ordering};
use std::time::Duration;

use gestpro_cliente::ligacao::{Falha, Ligacao, Limites, Pedido, Servidor};
use serde_json::{Value, json};
use servidor::{ServidorDeTeste, impressao, json as resposta, nova_chave};

const LIMITES: Limites = Limites {
    ligar: Duration::from_millis(500),
    pedido: Duration::from_millis(1000),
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
    let servidor = ServidorDeTeste::novo(resposta("503 Service Unavailable", "{}")).await;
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
