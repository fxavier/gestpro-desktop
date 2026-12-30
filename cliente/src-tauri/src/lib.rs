//! Cliente nativo: ligação ao servidor e nada mais. Nenhuma regra de negócio vive aqui.

mod certificado;
pub mod documentos;
pub mod ligacao;

use documentos::Documentos;
use ligacao::{Documento, Falha, Ligacao, Limites, Pedido, Resposta, Servidor};
use tauri::{Manager, State};

#[tauri::command]
async fn pedir(servidor: State<'_, Servidor>, pedido: Pedido) -> Result<Resposta, Falha> {
    servidor.pedir(pedido).await
}

#[tauri::command]
async fn abrir_pdf(
    servidor: State<'_, Servidor>,
    documentos: State<'_, Documentos>,
    caminho: String,
    testemunho: String,
) -> Result<Resposta, Falha> {
    let pdf = match servidor.pedir_pdf(caminho, testemunho).await? {
        Documento::Pdf(pdf) => pdf,
        Documento::Recusado(resposta) => return Ok(resposta),
    };
    let ficheiro = documentos
        .gravar(&pdf)
        .map_err(|_| Falha::DocumentoNaoAberto)?;
    open::that_detached(ficheiro).map_err(|_| Falha::DocumentoNaoAberto)?;
    Ok(Resposta {
        estado: 200,
        corpo: serde_json::Value::Null,
    })
}

#[tauri::command]
fn obter_ligacao(servidor: State<'_, Servidor>) -> Option<Ligacao> {
    servidor.obter()
}

#[tauri::command]
async fn definir_ligacao(servidor: State<'_, Servidor>, ligacao: Ligacao) -> Result<(), Falha> {
    servidor.definir(ligacao).await
}

/// A janela «principal» vem do tauri.conf.json.
pub fn executar() -> tauri::Result<()> {
    let app = tauri::Builder::default()
        .invoke_handler(tauri::generate_handler![
            pedir,
            abrir_pdf,
            obter_ligacao,
            definir_ligacao
        ])
        .build(tauri::generate_context!())?;
    // Aqui e não em `setup`, que corre já com a janela aberta e podia perder o primeiro pedido.
    // A local: em Windows, a de configuração segue o utilizador para outros computadores, e o segredo é só deste.
    let pasta = app.path().app_local_data_dir()?;
    app.manage(Servidor::abrir(&pasta, Limites::CONTRATO));
    let cache = app.path().app_cache_dir()?;
    app.manage(Documentos::abrir(&cache));
    app.run(|_, _| {});
    Ok(())
}
