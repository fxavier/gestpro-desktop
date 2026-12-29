//! Cliente nativo: ligação ao servidor e nada mais. Nenhuma regra de negócio vive aqui.

mod certificado;
pub mod ligacao;

use ligacao::{Falha, Ligacao, Limites, Pedido, Resposta, Servidor};
use tauri::{Manager, State};

#[tauri::command]
async fn pedir(servidor: State<'_, Servidor>, pedido: Pedido) -> Result<Resposta, Falha> {
    servidor.pedir(pedido).await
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
            obter_ligacao,
            definir_ligacao
        ])
        .build(tauri::generate_context!())?;
    // Aqui e não em `setup`, que corre já com a janela aberta e podia perder o primeiro pedido.
    let pasta = app.path().app_config_dir()?;
    app.manage(Servidor::abrir(&pasta, Limites::CONTRATO));
    app.run(|_, _| {});
    Ok(())
}
