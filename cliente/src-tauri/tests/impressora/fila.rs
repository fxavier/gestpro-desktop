use std::fs;
use std::os::unix::fs::symlink;
use std::path::Path;
use std::process::Command;
use std::time::{Duration, Instant};

use gestpro_cliente::impressora::{Ambiente, Entrega, Estado, Falha};
use serde_json::{Value, json};

use crate::{Pasta, ambiente, base64, com, um_megabyte};

const SEGREDO: &str = "NUIT-400123456-segredo";

fn chamada(nome: &str) -> Value {
    json!({ "tipo": "FILA", "nome": nome })
}

/// Liga os programas falsos à pasta do teste. Não se escrevem aqui: em Linux, correr um ficheiro
/// acabado de escrever falha às vezes, quando outro teste cria um processo ao mesmo tempo.
fn com_programas_falsos(pasta: &Pasta) -> Ambiente {
    let falsos = Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/impressora/programas");
    for programa in ["lp", "lpstat"] {
        symlink(falsos.join(programa), pasta.0.join(programa)).expect("ligação simbólica");
    }
    Ambiente {
        programas: pasta.0.clone(),
        ..ambiente()
    }
}

fn imprimir(pasta: &Pasta, nome: &str, octetos: &[u8]) -> Result<Entrega, Falha> {
    com(pasta, chamada(nome), com_programas_falsos(pasta)).imprimir(&base64(octetos))
}

#[test]
fn o_lp_recebe_a_fila_num_argumento_proprio_e_os_octetos_certos() {
    for nome in ["Talões", "-h evil", "a; touch /tmp/x $(id) 'b'"] {
        let pasta = Pasta::nova();
        assert_eq!(
            imprimir(&pasta, nome, &um_megabyte()),
            Ok(Entrega::SemConfirmacao)
        );
        let argumentos = fs::read_to_string(pasta.0.join("argumentos")).expect("argumentos");
        assert_eq!(
            argumentos.lines().collect::<Vec<_>>(),
            ["-d", nome, "-o", "raw"]
        );
        let octetos = fs::read(pasta.0.join("octetos")).expect("octetos");
        assert!(octetos == um_megabyte(), "octetos diferentes");
    }
}

#[test]
fn o_lp_que_recusa_ou_nao_existe_e_inacessivel() {
    for nome in ["inexistente", "faladora"] {
        assert_eq!(
            imprimir(&Pasta::nova(), nome, &um_megabyte()),
            Err(Falha::ImpressoraInacessivel),
            "{nome}"
        );
    }
    let pasta = Pasta::nova();
    let sem_programas = Ambiente {
        programas: pasta.0.join("nada"),
        ..ambiente()
    };
    let impressoras = com(&pasta, chamada("Talões"), sem_programas);
    assert_eq!(
        impressoras.imprimir("QQ=="),
        Err(Falha::ImpressoraInacessivel)
    );
    assert!(impressoras.listar().is_empty());
}

/// Já pode ter entregado o trabalho: não é uma falha limpa.
#[test]
fn o_lp_que_morre_ou_nao_acaba_fica_sem_confirmacao() {
    let pasta = Pasta::nova();
    assert_eq!(
        imprimir(&pasta, "morta", &um_megabyte()),
        Ok(Entrega::SemConfirmacao)
    );
    let pasta = Pasta::nova();
    let curto = Ambiente {
        trabalho: Duration::from_millis(500),
        ..com_programas_falsos(&pasta)
    };
    let inicio = Instant::now();
    assert_eq!(
        com(&pasta, chamada("parada"), curto).imprimir(&base64(&um_megabyte())),
        Ok(Entrega::SemConfirmacao)
    );
    assert!(inicio.elapsed() < Duration::from_secs(20));
}

#[test]
fn lista_as_filas_e_diz_se_a_escolhida_existe() {
    let pasta = Pasta::nova();
    let impressoras = com(&pasta, chamada("Talões"), com_programas_falsos(&pasta));
    assert_eq!(impressoras.listar(), ["Talões", "-estranha"]);
    assert_eq!(impressoras.estado(), Ok(Estado::Desconhecido));
    impressoras
        .definir(crate::escolha(chamada("outra")))
        .expect("escolha");
    assert_eq!(impressoras.estado(), Ok(Estado::Inacessivel));
}

/// Uma fila parada não pode impedir de imprimir, nem de mudar de impressora.
#[test]
fn um_lpstat_que_nao_responde_nao_prende_a_impressao() {
    let pasta = Pasta::nova();
    let falsos = Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/impressora/programas");
    symlink(falsos.join("lp"), pasta.0.join("lp")).expect("ligação simbólica");
    symlink(falsos.join("lpstat-parado"), pasta.0.join("lpstat")).expect("ligação simbólica");
    let lento = Ambiente {
        programas: pasta.0.clone(),
        listagem: Duration::from_secs(3),
        ..ambiente()
    };
    let impressoras = com(&pasta, chamada("Talões"), lento);
    std::thread::scope(|fios| {
        let pergunta = fios.spawn(|| {
            let inicio = Instant::now();
            (impressoras.estado(), inicio.elapsed())
        });
        std::thread::sleep(Duration::from_millis(300));
        let inicio = Instant::now();
        assert_eq!(impressoras.imprimir("QQ=="), Ok(Entrega::SemConfirmacao));
        assert!(
            inicio.elapsed() < Duration::from_secs(2),
            "esperou pela pergunta"
        );
        let (estado, demorou) = pergunta.join().expect("pergunta");
        assert_eq!(estado, Ok(Estado::Inacessivel));
        assert!(demorou < Duration::from_secs(10), "{demorou:?}");
    });
}

#[test]
fn um_lp_que_repete_o_trabalho_para_a_saida() {
    assert_eq!(
        imprimir(&Pasta::nova(), "faladora", SEGREDO.as_bytes()),
        Err(Falha::ImpressoraInacessivel)
    );
}

/// Corre o teste anterior noutro processo, para ver tudo o que o cliente escreve nos registos.
#[test]
fn o_trabalho_nunca_chega_aos_registos() {
    let saida = Command::new(std::env::current_exe().expect("este programa"))
        .args([
            "--exact",
            "fila::um_lp_que_repete_o_trabalho_para_a_saida",
            "--nocapture",
        ])
        .output()
        .expect("outro processo");
    let escrito = String::from_utf8_lossy(&[saida.stdout, saida.stderr].concat()).into_owned();
    assert!(escrito.contains("1 passed"), "{escrito}");
    assert!(!escrito.contains(SEGREDO), "o trabalho chegou aos registos");
    assert!(!escrito.contains(&base64(SEGREDO.as_bytes())));
}

/// Fila CUPS verdadeira que escreve para um ficheiro. Precisa de um CUPS preparado:
/// GESTPRO_PROVA_FILA diz a fila e GESTPRO_PROVA_FICHEIRO onde ela escreve.
#[test]
#[ignore = "precisa de uma fila CUPS para ficheiro"]
fn uma_fila_cups_verdadeira_recebe_os_mesmos_octetos() {
    let fila = std::env::var("GESTPRO_PROVA_FILA").expect("GESTPRO_PROVA_FILA");
    let ficheiro = std::env::var("GESTPRO_PROVA_FICHEIRO").expect("GESTPRO_PROVA_FICHEIRO");
    let pasta = Pasta::nova();
    let impressoras = com(&pasta, chamada(&fila), ambiente());
    assert!(impressoras.listar().contains(&fila));
    assert_eq!(impressoras.estado(), Ok(Estado::Desconhecido));
    assert_eq!(
        impressoras.imprimir(&base64(&um_megabyte())),
        Ok(Entrega::SemConfirmacao)
    );
    let prazo = Instant::now() + Duration::from_secs(30);
    let mut impresso = Vec::new();
    while impresso.len() < 1_000_000 && Instant::now() < prazo {
        std::thread::sleep(Duration::from_millis(200));
        impresso = fs::read(&ficheiro).unwrap_or_default();
    }
    assert!(impresso == um_megabyte(), "{} octetos", impresso.len());

    for nome in ["nao-existe", "-h127.0.0.1", "-n2"] {
        let outra = com(&Pasta::nova(), chamada(nome), ambiente());
        assert_eq!(
            outra.imprimir("QQ=="),
            Err(Falha::ImpressoraInacessivel),
            "{nome}"
        );
    }
}
