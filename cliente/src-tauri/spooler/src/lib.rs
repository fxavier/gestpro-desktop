//! Entrega octetos ao spooler do Windows, tal e qual. O único sítio do cliente onde há `unsafe`.
//! Nos outros sistemas só sobra `escrever_tudo`, para o seu teste correr em todos.

#[cfg(windows)]
mod windows;

#[cfg(windows)]
pub use windows::{imprimir, listar};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Falha {
    /// O spooler não aceitou nenhum octeto.
    NadaEnviado,
    /// Aceitou alguns: pode sair papel.
    Interrompido,
}

/// `escrever` devolve quantos octetos foram aceites, em `Err` se a chamada falhou.
/// Aceitar menos do que se pediu não é falha; aceitar zero é, ou nunca se acabava.
#[cfg(any(windows, test))]
fn escrever_tudo(
    mut octetos: &[u8],
    mut escrever: impl FnMut(&[u8]) -> Result<usize, usize>,
) -> Result<(), Falha> {
    let mut falha = Falha::NadaEnviado;
    while !octetos.is_empty() {
        let (Ok(aceites) | Err(aceites)) = match escrever(octetos) {
            Err(0) | Ok(0) => return Err(falha),
            Err(_) => return Err(Falha::Interrompido),
            aceites => aceites,
        };
        falha = Falha::Interrompido;
        octetos = octetos.get(aceites..).unwrap_or_default();
    }
    Ok(())
}

#[cfg(test)]
mod testes {
    use super::{Falha, escrever_tudo};

    /// Aceita no máximo três octetos de cada vez, e falha à chamada `falha_na`.
    fn escrita(falha_na: usize, resposta: Result<usize, usize>) -> (Result<(), Falha>, Vec<u8>) {
        let (mut chamadas, mut recebido) = (0, Vec::new());
        let resultado = escrever_tudo(b"0123456789", |octetos| {
            chamadas += 1;
            if chamadas == falha_na {
                return resposta;
            }
            let aceites = octetos.len().min(3);
            recebido.extend_from_slice(&octetos[..aceites]);
            Ok(aceites)
        });
        (resultado, recebido)
    }

    #[test]
    fn uma_escrita_parcial_continua_onde_ficou() {
        assert_eq!(
            escrita(usize::MAX, Err(0)),
            (Ok(()), b"0123456789".to_vec())
        );
    }

    #[test]
    fn so_a_falha_sem_nenhum_octeto_aceite_e_limpa() {
        assert_eq!(escrita(1, Err(0)).0, Err(Falha::NadaEnviado));
        assert_eq!(escrita(1, Ok(0)).0, Err(Falha::NadaEnviado));
        assert_eq!(escrita(1, Err(2)).0, Err(Falha::Interrompido));
        assert_eq!(escrita(2, Err(0)).0, Err(Falha::Interrompido));
        assert_eq!(escrita(2, Ok(0)).0, Err(Falha::Interrompido));
    }
}
