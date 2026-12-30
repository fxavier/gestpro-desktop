//! Impressora de talões deste Posto. Contrato em docs/contratos/ligacao-nativa.md.
//!
//! Aqui não se sabe o que é um talão: só há uma impressora e uma sequência de octetos. Os octetos têm
//! dados de clientes, por isso nenhuma falha os leva nem à mensagem do sistema: só um código.

pub mod comandos;
mod fila;
mod rede;

use std::fs::{self, File};
use std::io::{self, ErrorKind, Write};
use std::net::IpAddr;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard, PoisonError};
use std::time::Duration;

use serde::{Deserialize, Serialize};
use serde_json::Value;

const MAXIMO_DE_OCTETOS: usize = 1_000_000;

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Impressora {
    pub ligacao: Destino,
    pub colunas: u8,
    pub pagina_de_codigo: PaginaDeCodigo,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "tipo", rename_all = "UPPERCASE")]
pub enum Destino {
    Rede { endereco: String, porta: u16 },
    Fila { nome: String },
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PaginaDeCodigo {
    pub nome: NomeDePagina,
    /// O que esta impressora espera em `ESC t`: um octeto.
    pub numero: u8,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum NomeDePagina {
    #[serde(rename = "windows-1252")]
    Windows1252,
    #[serde(rename = "IBM00858")]
    Ibm00858,
    #[serde(rename = "IBM860")]
    Ibm860,
    #[serde(rename = "IBM850")]
    Ibm850,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Estado {
    Pronta,
    SemPapel,
    TampaAberta,
    Inacessivel,
    Desconhecido,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Entrega {
    Impressa,
    /// Pode ter saído papel, mas não se sabe.
    SemConfirmacao,
}

/// Serializa como `{ "codigo": "SEM_PAPEL" }`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(tag = "codigo", rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Falha {
    SemImpressora,
    ImpressoraInvalida,
    ImpressoraInacessivel,
    SemPapel,
    TampaAberta,
    ConteudoInvalido,
    ImpressoraNaoGuardada,
}

/// Tempos e lugares que os testes encurtam ou trocam.
#[derive(Clone)]
pub struct Ambiente {
    pub ligar: Duration,
    /// Espera por cada resposta ao pedido de estado.
    pub estado: Duration,
    /// Espera pela confirmação final, e também por uma impressora que deixou de aceitar octetos.
    pub confirmacao: Duration,
    /// Espera pela lista das filas.
    pub listagem: Duration,
    /// Limite de um trabalho inteiro: o `lp`, o spooler ou o envio pela rede.
    pub trabalho: Duration,
    /// Onde estão o `lp` e o `lpstat`. Não se procuram no PATH.
    pub programas: PathBuf,
}

impl Ambiente {
    pub fn contrato() -> Self {
        Self {
            ligar: Duration::from_secs(5),
            estado: Duration::from_secs(2),
            confirmacao: Duration::from_secs(10),
            listagem: Duration::from_secs(5),
            trabalho: Duration::from_secs(30),
            programas: PathBuf::from("/usr/bin"),
        }
    }
}

pub struct Impressoras {
    ficheiro: PathBuf,
    ambiente: Ambiente,
    escolhida: Mutex<Option<Impressora>>,
    /// Quem o tem está a falar com a impressora.
    vez: Mutex<()>,
}

impl Impressoras {
    /// Um ficheiro em falta, ilegível ou inválido vale como «ainda não se escolheu».
    pub fn abrir(pasta: &Path, ambiente: Ambiente) -> Self {
        let ficheiro = pasta.join("impressora.json");
        let escolhida = fs::read(&ficheiro)
            .ok()
            .and_then(|octetos| serde_json::from_slice(&octetos).ok())
            .filter(Impressora::valida);
        Self {
            ficheiro,
            ambiente,
            escolhida: Mutex::new(escolhida),
            vez: Mutex::new(()),
        }
    }

    pub fn listar(&self) -> Vec<String> {
        fila::listar(&self.ambiente)
    }

    pub fn obter(&self) -> Option<Impressora> {
        trancar(&self.escolhida).clone()
    }

    /// Recebe o JSON por ler, para que um valor fora do contrato dê o código e não um erro do Tauri.
    pub fn definir(&self, impressora: Value) -> Result<(), Falha> {
        let nova: Option<Impressora> =
            serde_json::from_value(impressora).map_err(|_| Falha::ImpressoraInvalida)?;
        if nova.as_ref().is_some_and(|i| !i.valida()) {
            return Err(Falha::ImpressoraInvalida);
        }
        let mut escolhida = trancar(&self.escolhida);
        self.guardar(nova.as_ref())
            .map_err(|_| Falha::ImpressoraNaoGuardada)?;
        *escolhida = nova;
        Ok(())
    }

    pub fn estado(&self) -> Result<Estado, Falha> {
        Ok(match self.obter().ok_or(Falha::SemImpressora)?.ligacao {
            Destino::Rede { endereco, porta } => {
                // Muitas impressoras só aceitam uma ligação: a pergunta também espera a sua vez.
                let _vez = trancar(&self.vez);
                rede::estado(&endereco, porta, &self.ambiente)
            }
            Destino::Fila { nome } => {
                let existe = self.listar().iter().any(|f| f.eq_ignore_ascii_case(&nome));
                if existe {
                    Estado::Desconhecido
                } else {
                    Estado::Inacessivel
                }
            }
        })
    }

    pub fn imprimir(&self, conteudo: &str) -> Result<Entrega, Falha> {
        let octetos = descodificar(conteudo).ok_or(Falha::ConteudoInvalido)?;
        let _vez = trancar(&self.vez);
        match self.obter().ok_or(Falha::SemImpressora)?.ligacao {
            Destino::Rede { endereco, porta } => {
                rede::imprimir(&endereco, porta, &octetos, &self.ambiente)
            }
            Destino::Fila { nome } => fila::imprimir(&nome, octetos, &self.ambiente),
        }
    }

    /// Escreve ao lado e troca, para uma falha a meio nunca estragar a escolha anterior.
    fn guardar(&self, impressora: Option<&Impressora>) -> io::Result<()> {
        let Some(impressora) = impressora else {
            return match fs::remove_file(&self.ficheiro) {
                Err(erro) if erro.kind() != ErrorKind::NotFound => Err(erro),
                _ => Ok(()),
            };
        };
        if let Some(pasta) = self.ficheiro.parent() {
            fs::create_dir_all(pasta)?;
        }
        let novo = self.ficheiro.with_extension("novo");
        let mut escrita = File::create(&novo)?;
        escrita.write_all(&serde_json::to_vec(impressora)?)?;
        escrita.sync_all()?;
        drop(escrita);
        fs::rename(&novo, &self.ficheiro)
    }
}

impl Impressora {
    fn valida(&self) -> bool {
        matches!(self.colunas, 32 | 42 | 48)
            && match &self.ligacao {
                Destino::Rede { endereco, porta } => *porta != 0 && e_anfitriao(endereco),
                Destino::Fila { nome } => {
                    !nome.trim().is_empty() && !nome.contains(char::is_control)
                }
            }
    }
}

/// Um IP ou um nome de rede, e nada à volta: nem esquema, porta, caminho ou credenciais.
fn e_anfitriao(endereco: &str) -> bool {
    let nome = |n: &str| {
        !n.is_empty()
            && !n.starts_with('-')
            && n.bytes()
                .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_')
    };
    endereco.parse::<IpAddr>().is_ok() || (endereco.len() <= 253 && endereco.split('.').all(nome))
}

/// Base64 com o alfabeto normal e enchimento. `None` também se vier vazio ou passar do limite.
fn descodificar(texto: &str) -> Option<Vec<u8>> {
    let texto = texto.as_bytes();
    if !texto.len().is_multiple_of(4) || texto.len() / 4 * 3 > MAXIMO_DE_OCTETOS + 2 {
        return None;
    }
    let digitos = texto
        .strip_suffix(b"==")
        .or_else(|| texto.strip_suffix(b"="))
        .unwrap_or(texto);
    let mut octetos = Vec::with_capacity(texto.len() / 4 * 3);
    for grupo in digitos.chunks(4) {
        let mut bits = 0u32;
        for digito in grupo {
            let valor = match digito {
                b'A'..=b'Z' => digito - b'A',
                b'a'..=b'z' => digito - b'a' + 26,
                b'0'..=b'9' => digito - b'0' + 52,
                b'+' => 62,
                b'/' => 63,
                _ => return None,
            };
            bits = bits << 6 | u32::from(valor);
        }
        bits <<= 6 * (4 - grupo.len());
        let [_, tres @ ..] = bits.to_be_bytes();
        let (certos, sobra) = tres.split_at(grupo.len() - 1);
        if sobra.iter().any(|o| *o != 0) {
            return None;
        }
        octetos.extend_from_slice(certos);
    }
    (1..=MAXIMO_DE_OCTETOS)
        .contains(&octetos.len())
        .then_some(octetos)
}

fn trancar<T>(cadeado: &Mutex<T>) -> MutexGuard<'_, T> {
    cadeado.lock().unwrap_or_else(PoisonError::into_inner)
}
