use std::net::TcpListener;
use std::sync::Arc;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::thread;
use std::time::{Duration, Instant};

use gestpro_cliente::impressora::{Ambiente, Entrega, Estado, Falha};
use serde_json::{Value, json};

use crate::falsa::{COM_PAPEL, Falsa, SEM_AVARIA};
use crate::{Pasta, ambiente, base64, com, um_megabyte};

const TALAO: &[u8] = b"\x1b@Pao\x00\x0a\x1a\x1dV\x00";

pub fn em(porta: u16) -> Value {
    json!({ "tipo": "REDE", "endereco": "127.0.0.1", "porta": porta })
}

fn imprimir(falsa: &Falsa, octetos: &[u8], ambiente: Ambiente) -> Result<Entrega, Falha> {
    com(&Pasta::nova(), em(falsa.porta), ambiente).imprimir(&base64(octetos))
}

fn estado(falsa: &Falsa, ambiente: Ambiente) -> Result<Estado, Falha> {
    com(&Pasta::nova(), em(falsa.porta), ambiente).estado()
}

#[test]
fn recebe_exactamente_os_octetos_enviados() {
    for octetos in [TALAO.to_vec(), vec![0], um_megabyte()] {
        let falsa = Falsa::boa();
        assert_eq!(
            imprimir(&falsa, &octetos, ambiente()),
            Ok(Entrega::Impressa)
        );
        assert!(falsa.recebido() == octetos, "octetos diferentes");
        falsa.nada_recebido(); // nem mais nada depois
    }
}

#[test]
fn sem_papel_ou_de_tampa_aberta_nao_envia_nada() {
    for (avaria, papel, falha, esperado) in [
        (SEM_AVARIA, 0x72, Falha::SemPapel, Estado::SemPapel),
        (0x32, SEM_AVARIA, Falha::SemPapel, Estado::SemPapel),
        (0x16, 0x72, Falha::TampaAberta, Estado::TampaAberta),
    ] {
        let falsa = Falsa::nova(move |fio| {
            fio.pergunta(2);
            fio.diz(avaria);
            if avaria == SEM_AVARIA {
                fio.pergunta(4);
                fio.diz(papel);
            }
            fio.espera_o_fim();
        });
        assert_eq!(imprimir(&falsa, TALAO, ambiente()), Err(falha));
        falsa.nada_recebido();
        assert_eq!(estado(&falsa, ambiente()), Ok(esperado));
    }
}

#[test]
fn papel_quase_no_fim_ainda_imprime() {
    let falsa = Falsa::nova(|fio| {
        fio.estado(SEM_AVARIA, 0x1E);
        fio.trabalho();
        fio.diz(0x03);
        fio.espera_o_fim();
    });
    assert_eq!(imprimir(&falsa, TALAO, ambiente()), Ok(Entrega::Impressa));
}

/// Com `GS a` ligado, a impressora manda sozinha grupos de quatro octetos. Só o primeiro se distingue de uma resposta.
#[test]
fn um_aviso_automatico_nao_confirma_a_impressao() {
    let curto = Ambiente {
        confirmacao: Duration::from_millis(400),
        ..ambiente()
    };
    for aviso in [[0x38, 0, 0, 0x0F], [0x18, 0, 0x0C, 0x0F], [0x10, 0, 0, 0]] {
        for (antes, depois) in [(4, 0), (0, 4), (2, 2)] {
            let com_aviso = move |confirma: bool| {
                Falsa::nova(move |fio| {
                    fio.estado(SEM_AVARIA, SEM_AVARIA);
                    // Partido, uma parte antes do trabalho e outra depois.
                    aviso[..antes].iter().for_each(|o| fio.diz(*o));
                    fio.trabalho();
                    aviso[4 - depois..].iter().for_each(|o| fio.diz(*o));
                    if confirma {
                        fio.diz(COM_PAPEL);
                    }
                    fio.espera_o_fim();
                })
            };
            let caso = format!("{aviso:x?} {antes}+{depois}");
            assert_eq!(
                imprimir(&com_aviso(false), TALAO, curto.clone()),
                Ok(Entrega::SemConfirmacao),
                "{caso}"
            );
            assert_eq!(
                imprimir(&com_aviso(true), TALAO, ambiente()),
                Ok(Entrega::Impressa),
                "{caso}"
            );
        }
    }
}

/// O aviso também pode chegar entre a pergunta e a resposta.
#[test]
fn um_aviso_automatico_nao_se_confunde_com_o_estado() {
    let falsa = Falsa::nova(|fio| {
        fio.pergunta(2);
        for octeto in [0x18, 0x00, 0x12, 0x0F, SEM_AVARIA] {
            fio.diz(octeto);
        }
        fio.pergunta(4);
        fio.diz(0x72);
        fio.espera_o_fim();
    });
    assert_eq!(estado(&falsa, ambiente()), Ok(Estado::SemPapel));
}

#[test]
fn uma_confirmacao_a_dizer_que_acabou_o_papel_nao_confirma() {
    let falsa = Falsa::nova(|fio| {
        fio.estado(SEM_AVARIA, SEM_AVARIA);
        fio.trabalho();
        fio.diz(0x0C);
        fio.espera_o_fim();
    });
    assert_eq!(
        imprimir(&falsa, TALAO, ambiente()),
        Ok(Entrega::SemConfirmacao)
    );
}

#[test]
fn sem_resposta_ao_estado_envia_na_mesma() {
    let falsa = Falsa::nova(|fio| {
        fio.pergunta(2);
        fio.trabalho();
        fio.diz(COM_PAPEL);
        fio.espera_o_fim();
    });
    let curto = Ambiente {
        estado: Duration::from_millis(200),
        ..ambiente()
    };
    assert_eq!(
        imprimir(&falsa, TALAO, curto.clone()),
        Ok(Entrega::Impressa)
    );
    assert_eq!(falsa.recebido(), TALAO);
    assert_eq!(estado(&falsa, curto), Ok(Estado::Desconhecido));
}

#[test]
fn uma_resposta_lenta_dentro_do_tempo_conta() {
    let falsa = Falsa::nova(|fio| {
        fio.pergunta(2);
        thread::sleep(Duration::from_millis(300));
        fio.diz(SEM_AVARIA);
        fio.pergunta(4);
        thread::sleep(Duration::from_millis(300));
        fio.diz(SEM_AVARIA);
        fio.trabalho();
        thread::sleep(Duration::from_millis(500));
        fio.diz(COM_PAPEL);
        fio.espera_o_fim();
    });
    assert_eq!(imprimir(&falsa, TALAO, ambiente()), Ok(Entrega::Impressa));
    assert_eq!(falsa.recebido(), TALAO);
}

/// Uma resposta ao estado que chega depois do tempo não pode passar pela confirmação final.
#[test]
fn a_resposta_atrasada_ao_estado_nao_confirma_a_impressao() {
    let falsa = Falsa::nova(|fio| {
        fio.pergunta(2);
        fio.trabalho();
        fio.diz(SEM_AVARIA);
        fio.espera_o_fim();
    });
    let curto = Ambiente {
        estado: Duration::from_millis(100),
        confirmacao: Duration::from_millis(500),
        ..ambiente()
    };
    assert_eq!(imprimir(&falsa, TALAO, curto), Ok(Entrega::SemConfirmacao));
}

#[test]
fn sem_resposta_final_fica_sem_confirmacao_no_tempo_marcado() {
    let falsa = Falsa::nova(|fio| {
        fio.estado(SEM_AVARIA, SEM_AVARIA);
        fio.trabalho();
        fio.espera_o_fim();
    });
    let curto = Ambiente {
        confirmacao: Duration::from_millis(500),
        ..ambiente()
    };
    let inicio = Instant::now();
    assert_eq!(imprimir(&falsa, TALAO, curto), Ok(Entrega::SemConfirmacao));
    assert!(inicio.elapsed() >= Duration::from_millis(500));
    assert_eq!(falsa.recebido(), TALAO);
    assert_eq!(Ambiente::contrato().confirmacao, Duration::from_secs(10));
}

#[test]
fn ligacao_recusada_e_inacessivel() {
    let porta = {
        let escuta = TcpListener::bind("127.0.0.1:0").expect("porta livre");
        escuta.local_addr().expect("morada").port()
    };
    let impressoras = com(&Pasta::nova(), em(porta), ambiente());
    assert_eq!(
        impressoras.imprimir("QQ=="),
        Err(Falha::ImpressoraInacessivel)
    );
    assert_eq!(impressoras.estado(), Ok(Estado::Inacessivel));
}

#[test]
fn ligacao_cortada_antes_do_trabalho_e_inacessivel() {
    let falsa = Falsa::nova(|fio| fio.pergunta(2));
    assert_eq!(
        imprimir(&falsa, TALAO, ambiente()),
        Err(Falha::ImpressoraInacessivel)
    );
    assert_eq!(estado(&falsa, ambiente()), Ok(Estado::Inacessivel));
}

/// Pode ter saído papel: nunca é uma falha limpa. Com 1 MB o corte dá-se a meio do envio;
/// com poucos octetos, só se nota à espera da confirmação.
#[test]
fn ligacao_cortada_depois_do_primeiro_octeto_fica_sem_confirmacao() {
    for octetos in [um_megabyte(), TALAO.to_vec()] {
        let falsa = Falsa::nova(|fio| {
            fio.estado(SEM_AVARIA, SEM_AVARIA);
            fio.le(1);
        });
        assert_eq!(
            imprimir(&falsa, &octetos, ambiente()),
            Ok(Entrega::SemConfirmacao)
        );
    }
}

#[test]
fn uma_impressora_que_deixa_de_aceitar_octetos_nao_prende_a_aplicacao() {
    let falsa = Falsa::nova(|fio| {
        fio.estado(SEM_AVARIA, SEM_AVARIA);
        fio.le(1);
        thread::sleep(Duration::from_secs(60));
    });
    let curto = Ambiente {
        confirmacao: Duration::from_millis(500),
        ..ambiente()
    };
    let inicio = Instant::now();
    assert_eq!(
        imprimir(&falsa, &um_megabyte(), curto),
        Ok(Entrega::SemConfirmacao)
    );
    assert!(inicio.elapsed() < Duration::from_secs(30));
}

#[test]
fn dois_trabalhos_ao_mesmo_tempo_nao_se_misturam() {
    let abertas = Arc::new(AtomicUsize::new(0));
    let falsa = Falsa::nova(move |fio| {
        let outras = abertas.fetch_add(1, Ordering::SeqCst);
        fio.estado(SEM_AVARIA, SEM_AVARIA);
        fio.trabalho();
        thread::sleep(Duration::from_millis(200));
        abertas.fetch_sub(1, Ordering::SeqCst);
        // Só confirma um trabalho que teve a impressora só para si.
        if outras == 0 {
            fio.diz(COM_PAPEL);
        }
    });
    let impressoras = com(&Pasta::nova(), em(falsa.porta), ambiente());
    thread::scope(|s| {
        let trabalhos = b"AB".map(|letra| {
            let impressoras = &impressoras;
            s.spawn(move || impressoras.imprimir(&base64(&vec![letra; 200_000])))
        });
        for trabalho in trabalhos {
            assert_eq!(trabalho.join().expect("trabalho"), Ok(Entrega::Impressa));
        }
    });
    let mut recebidos = [falsa.recebido(), falsa.recebido()];
    recebidos.sort();
    assert!(recebidos == [vec![b'A'; 200_000], vec![b'B'; 200_000]]);
}

/// Muitas impressoras só atendem uma ligação de cada vez.
#[test]
fn a_pergunta_pelo_estado_espera_pelo_trabalho_em_curso() {
    let ocupada = Arc::new(AtomicUsize::new(0));
    let falsa = Falsa::nova(move |fio| {
        let outras = ocupada.fetch_add(1, Ordering::SeqCst);
        fio.estado(if outras == 0 { SEM_AVARIA } else { 0x16 }, SEM_AVARIA);
        fio.trabalho();
        thread::sleep(Duration::from_millis(500));
        ocupada.fetch_sub(1, Ordering::SeqCst);
        fio.diz(COM_PAPEL);
    });
    let impressoras = com(&Pasta::nova(), em(falsa.porta), ambiente());
    thread::scope(|s| {
        let trabalho = s.spawn(|| impressoras.imprimir(&base64(TALAO)));
        assert_eq!(falsa.recebido(), TALAO);
        assert_eq!(impressoras.estado(), Ok(Estado::Pronta));
        assert_eq!(trabalho.join().expect("trabalho"), Ok(Entrega::Impressa));
    });
}
