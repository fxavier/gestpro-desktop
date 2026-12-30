mod falsa;
#[cfg(unix)]
mod fila;
#[cfg(windows)]
mod fila_windows;
mod rede;

use std::path::PathBuf;
use std::sync::atomic::{AtomicU32, Ordering};
use std::time::Duration;

use gestpro_cliente::impressora::{Ambiente, Falha, Impressoras};
use serde_json::{Value, json};

/// Pasta própria de cada teste, apagada no fim.
struct Pasta(PathBuf);

impl Pasta {
    fn nova() -> Self {
        static N: AtomicU32 = AtomicU32::new(0);
        let n = N.fetch_add(1, Ordering::Relaxed);
        let nome = format!("gestpro-impressora-{}-{n}", std::process::id());
        let pasta = std::env::temp_dir().join(nome);
        std::fs::create_dir_all(&pasta).expect("pasta");
        Self(pasta)
    }
}

impl Drop for Pasta {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

/// Folgado, para uma máquina lenta não falhar os testes; os do tempo encurtam-no.
fn ambiente() -> Ambiente {
    Ambiente {
        ligar: Duration::from_secs(5),
        estado: Duration::from_secs(5),
        confirmacao: Duration::from_secs(10),
        listagem: Duration::from_secs(20),
        trabalho: Duration::from_secs(20),
        ..Ambiente::contrato()
    }
}

fn escolha(ligacao: Value) -> Value {
    json!({
        "ligacao": ligacao,
        "colunas": 42,
        "paginaDeCodigo": { "nome": "windows-1252", "numero": 16 }
    })
}

fn com(pasta: &Pasta, ligacao: Value, ambiente: Ambiente) -> Impressoras {
    let impressoras = Impressoras::abrir(&pasta.0, ambiente);
    impressoras.definir(escolha(ligacao)).expect("escolha");
    impressoras
}

/// Como a interface o faz, com enchimento.
fn base64(octetos: &[u8]) -> String {
    const ALFABETO: &[u8] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut texto = String::new();
    for grupo in octetos.chunks(3) {
        let bits = grupo
            .iter()
            .chain([0, 0].iter())
            .take(3)
            .fold(0usize, |b, o| b << 8 | usize::from(*o));
        for i in 0..4 {
            texto.push(if i <= grupo.len() {
                char::from(ALFABETO[bits >> (18 - 6 * i) & 63])
            } else {
                '='
            });
        }
    }
    texto
}

/// Todos os octetos, incluindo 0x00, 0x0A e 0x1A, até 1 MB certo.
fn um_megabyte() -> Vec<u8> {
    (0..=255u8).cycle().take(1_000_000).collect()
}

#[test]
fn guarda_a_escolha_e_volta_a_le_la() {
    let pasta = Pasta::nova();
    let rede = escolha(json!({ "tipo": "REDE", "endereco": "192.168.1.50", "porta": 9100 }));
    let fila = escolha(json!({ "tipo": "FILA", "nome": "Talões do balcão" }));
    for esperada in [rede, fila] {
        let impressoras = Impressoras::abrir(&pasta.0, ambiente());
        impressoras.definir(esperada.clone()).expect("escolha");
        let relida = Impressoras::abrir(&pasta.0, ambiente()).obter();
        assert_eq!(serde_json::to_value(relida).expect("json"), esperada);
    }
    let impressoras = Impressoras::abrir(&pasta.0, ambiente());
    impressoras.definir(Value::Null).expect("sem impressora");
    impressoras.definir(Value::Null).expect("outra vez");
    assert_eq!(impressoras.obter(), None);
    assert_eq!(Impressoras::abrir(&pasta.0, ambiente()).obter(), None);
}

#[test]
fn sem_escolha_ou_com_o_ficheiro_estragado_nao_ha_impressora() {
    let pasta = Pasta::nova();
    std::fs::write(pasta.0.join("impressora.json"), "{\"ligacao\":").expect("ficheiro");
    let impressoras = Impressoras::abrir(&pasta.0, ambiente());
    assert_eq!(impressoras.obter(), None);
    assert_eq!(impressoras.estado(), Err(Falha::SemImpressora));
    assert_eq!(impressoras.imprimir("QQ=="), Err(Falha::SemImpressora));
}

#[test]
fn recusa_uma_escolha_que_nao_serve_e_mantem_a_anterior() {
    let pasta = Pasta::nova();
    let boa = json!({ "tipo": "REDE", "endereco": "impressora-1.loja.local", "porta": 9100 });
    let impressoras = com(&pasta, boa, ambiente());
    let anterior = impressoras.obter();

    let mut mas = Vec::new();
    for endereco in [
        "",
        " ",
        "10.0.0.5/talao",
        "ana:segredo@10.0.0.5",
        "ana@10.0.0.5",
        "http://10.0.0.5",
        "10.0.0.5:9100",
        "10.0.0.5?a",
        "10.0.0.5#a",
        "10.0.0.5 ",
        "10..5",
        "-loja",
        "a\\b",
        "a\0b",
    ] {
        mas.push(escolha(
            json!({ "tipo": "REDE", "endereco": endereco, "porta": 9100 }),
        ));
    }
    for porta in [json!(0), json!(65536), json!(-1), json!("9100")] {
        mas.push(escolha(
            json!({ "tipo": "REDE", "endereco": "10.0.0.5", "porta": porta }),
        ));
    }
    for nome in ["", "  ", "a\nb", "a\0b"] {
        mas.push(escolha(json!({ "tipo": "FILA", "nome": nome })));
    }
    mas.push(escolha(json!({ "tipo": "USB", "nome": "x" })));
    let fila = || escolha(json!({ "tipo": "FILA", "nome": "x" }));
    for (campo, valor) in [
        ("colunas", json!(40)),
        (
            "paginaDeCodigo",
            json!({ "nome": "windows-1251", "numero": 16 }),
        ),
        ("paginaDeCodigo", json!({ "nome": "IBM850", "numero": 256 })),
    ] {
        let mut ma = fila();
        ma[campo] = valor;
        mas.push(ma);
    }

    for ma in mas {
        assert_eq!(
            impressoras.definir(ma.clone()),
            Err(Falha::ImpressoraInvalida),
            "{ma}"
        );
    }
    assert_eq!(impressoras.obter(), anterior);
    impressoras.definir(fila()).expect("a base dos casos serve");
}

#[test]
fn uma_escolha_que_nao_se_consegue_gravar_nao_fica() {
    let pasta = Pasta::nova();
    let ocupado = pasta.0.join("ficheiro");
    std::fs::write(&ocupado, "").expect("ficheiro");
    let impressoras = Impressoras::abrir(&ocupado, ambiente());
    let escolhida = escolha(json!({ "tipo": "FILA", "nome": "x" }));
    assert_eq!(
        impressoras.definir(escolhida),
        Err(Falha::ImpressoraNaoGuardada)
    );
    assert_eq!(impressoras.obter(), None);
}

#[test]
fn recusa_conteudo_que_nao_e_base64_ou_passa_de_um_megabyte() {
    let falsa = falsa::Falsa::boa();
    let pasta = Pasta::nova();
    let impressoras = com(&pasta, rede::em(falsa.porta), ambiente());
    let mut maior = um_megabyte();
    maior.push(0);
    let maior = base64(&maior);
    for mau in [
        "", "Q", "QQ", "QQ=", "Q===", "====", "QR==", "QUJ=", "Q=Q=", "QQ==QQ==", "QUI\n", "Q-_Q",
        "çç", &maior,
    ] {
        let inicio: String = mau.chars().take(10).collect();
        assert_eq!(
            impressoras.imprimir(mau),
            Err(Falha::ConteudoInvalido),
            "{inicio}"
        );
    }
}

#[test]
fn as_falhas_sao_so_o_codigo_do_contrato() {
    for (falha, codigo) in [
        (Falha::SemImpressora, "SEM_IMPRESSORA"),
        (Falha::ImpressoraInvalida, "IMPRESSORA_INVALIDA"),
        (Falha::ImpressoraInacessivel, "IMPRESSORA_INACESSIVEL"),
        (Falha::SemPapel, "SEM_PAPEL"),
        (Falha::TampaAberta, "TAMPA_ABERTA"),
        (Falha::ConteudoInvalido, "CONTEUDO_INVALIDO"),
        (Falha::ImpressoraNaoGuardada, "IMPRESSORA_NAO_GUARDADA"),
    ] {
        assert_eq!(
            serde_json::to_value(falha).expect("json"),
            json!({ "codigo": codigo })
        );
    }
}
