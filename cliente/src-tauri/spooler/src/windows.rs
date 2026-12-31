use std::ffi::c_void;
use std::ptr;

use windows_sys::Win32::Graphics::Printing::{
    AbortPrinter, ClosePrinter, DOC_INFO_1W, EndDocPrinter, EndPagePrinter, EnumPrintersW,
    OpenPrinterW, PRINTER_ENUM_CONNECTIONS, PRINTER_ENUM_LOCAL, PRINTER_HANDLE, PRINTER_INFO_4W,
    StartDocPrinterW, StartPagePrinter, WritePrinter,
};

use crate::{Falha, escrever_tudo};

const MAXIMO_POR_ESCRITA: usize = 64 * 1024;

/// Fecha-se sozinha em todos os caminhos.
struct Fila(PRINTER_HANDLE);

impl Drop for Fila {
    fn drop(&mut self) {
        // SAFETY: o identificador veio de OpenPrinterW e só aqui se fecha.
        // Se falhar não há nada a fazer: o trabalho já foi entregue ou abandonado.
        unsafe { ClosePrinter(self.0) };
    }
}

fn texto(texto: &str) -> Vec<u16> {
    texto.encode_utf16().chain([0]).collect()
}

pub fn imprimir(nome: &str, octetos: &[u8]) -> Result<(), Falha> {
    let nome = texto(nome);
    let mut identificador = PRINTER_HANDLE::default();
    // SAFETY: `nome` acaba em zero e vive durante a chamada; o resultado vai para uma variável nossa.
    if unsafe { OpenPrinterW(nome.as_ptr(), &mut identificador, ptr::null()) } == 0 {
        return Err(Falha::NadaEnviado);
    }
    let fila = Fila(identificador);

    let (mut titulo, mut tipo) = (texto("GestPro"), texto("RAW"));
    let documento = DOC_INFO_1W {
        pDocName: titulo.as_mut_ptr(),
        pOutputFile: ptr::null_mut(),
        pDatatype: tipo.as_mut_ptr(),
    };
    // SAFETY: a estrutura é a do nível 1 e os seus textos, acabados em zero, vivem durante a chamada.
    if unsafe { StartDocPrinterW(fila.0, 1, &documento) } == 0 {
        return Err(Falha::NadaEnviado);
    }
    let resultado = escrever_pagina(&fila, octetos);
    if resultado.is_err() {
        // SAFETY: identificador aberto. É só para não deixar meio trabalho na fila: se falhar,
        // o resultado já diz o que se sabe.
        unsafe { AbortPrinter(fila.0) };
        return resultado;
    }
    // SAFETY: identificador aberto, com um documento começado.
    if unsafe { EndDocPrinter(fila.0) } == 0 {
        return Err(Falha::Interrompido);
    }
    Ok(())
}

fn escrever_pagina(fila: &Fila, octetos: &[u8]) -> Result<(), Falha> {
    // SAFETY: identificador aberto, com um documento começado.
    if unsafe { StartPagePrinter(fila.0) } == 0 {
        return Err(Falha::NadaEnviado);
    }
    escrever_tudo(octetos, |resto| {
        let pedidos = resto.len().min(MAXIMO_POR_ESCRITA);
        let mut aceites = 0;
        // SAFETY: `pedidos` nunca passa do tamanho de `resto`, que vive durante a chamada.
        let correu = unsafe {
            WritePrinter(
                fila.0,
                resto.as_ptr().cast::<c_void>(),
                pedidos as u32,
                &mut aceites,
            )
        };
        if correu == 0 {
            Err(aceites as usize)
        } else {
            Ok(aceites as usize)
        }
    })?;
    // SAFETY: identificador aberto, com uma página começada.
    if unsafe { EndPagePrinter(fila.0) } == 0 {
        return Err(Falha::Interrompido);
    }
    Ok(())
}

/// As filas locais e as ligadas pela rede. Vazia se o spooler não responder.
pub fn listar() -> Vec<String> {
    // Entre perguntar o tamanho e pedir a lista pode aparecer outra fila: tenta-se de novo.
    let mut octetos = 0;
    for _ in 0..5 {
        // u64 para o alinhamento servir aos ponteiros das estruturas.
        let mut memoria = vec![0u64; (octetos as usize).div_ceil(8)];
        let (mut precisos, mut quantas) = (0, 0);
        // SAFETY: a memória tem pelo menos `octetos` octetos; os contadores são variáveis nossas.
        let correu = unsafe {
            EnumPrintersW(
                PRINTER_ENUM_LOCAL | PRINTER_ENUM_CONNECTIONS,
                ptr::null(),
                4,
                memoria.as_mut_ptr().cast::<u8>(),
                octetos,
                &mut precisos,
                &mut quantas,
            )
        };
        if correu != 0 {
            // SAFETY: a chamada correu bem, por isso a memória começa por `quantas` estruturas do nível 4.
            let filas = unsafe {
                std::slice::from_raw_parts(
                    memoria.as_ptr().cast::<PRINTER_INFO_4W>(),
                    quantas as usize,
                )
            };
            return filas.iter().filter_map(nome).collect();
        }
        if precisos <= octetos {
            break;
        }
        octetos = precisos;
    }
    Vec::new()
}

fn nome(fila: &PRINTER_INFO_4W) -> Option<String> {
    if fila.pPrinterName.is_null() {
        return None;
    }
    let mut tamanho = 0;
    // SAFETY: o spooler devolve um texto acabado em zero, dentro da memória que ainda está viva;
    // não se lê para lá do zero.
    let unidades = unsafe {
        while *fila.pPrinterName.add(tamanho) != 0 {
            tamanho += 1;
        }
        std::slice::from_raw_parts(fila.pPrinterName, tamanho)
    };
    Some(String::from_utf16_lossy(unidades))
}
