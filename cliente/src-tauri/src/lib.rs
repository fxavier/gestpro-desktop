//! Cliente nativo: ligação ao servidor e nada mais. Nenhuma regra de negócio vive aqui.

#[cfg(feature = "actualizador")]
pub mod actualizador;
mod certificado;
pub mod documentos;
pub mod impressora;
pub mod ligacao;

use documentos::Documentos;
use impressora::{Ambiente, Impressoras, comandos};
use ligacao::{Documento, Falha, Ligacao, Limites, Pedido, Resposta, Servidor};
use tauri::{AppHandle, Manager, State};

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
    let pedido = servidor.pedir_ficheiro(caminho, testemunho, "application/pdf");
    let pdf = match pedido.await? {
        Documento::Ficheiro(pdf) => pdf,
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
async fn guardar_diagnostico(
    app: AppHandle,
    servidor: State<'_, Servidor>,
    testemunho: String,
) -> Result<Resposta, Falha> {
    let transferencias = app.path().download_dir().ok();
    documentos::guardar_diagnostico(&servidor, transferencias, testemunho).await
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
    let construtor = tauri::Builder::default();
    #[cfg(feature = "actualizador")]
    let construtor = construtor.plugin(tauri_plugin_updater::Builder::new().build());
    let app = construtor
        .invoke_handler(tauri::generate_handler![
            pedir,
            abrir_pdf,
            guardar_diagnostico,
            obter_ligacao,
            definir_ligacao,
            comandos::listar_impressoras,
            comandos::obter_impressora,
            comandos::definir_impressora,
            comandos::estado_impressora,
            comandos::imprimir
        ])
        .build(tauri::generate_context!())?;
    // Aqui e não em `setup`, que corre já com a janela aberta e podia perder o primeiro pedido.
    // A local: em Windows, a de configuração segue o utilizador para outros computadores, e o segredo é só deste.
    let pasta = app.path().app_local_data_dir()?;
    app.manage(Servidor::abrir(&pasta, Limites::CONTRATO));
    app.manage(Impressoras::abrir(&pasta, Ambiente::contrato()));
    let cache = app.path().app_cache_dir()?;
    app.manage(Documentos::abrir(&cache));
    #[cfg(feature = "actualizador")]
    actualizador::ensaiar(app.handle());
    app.run(|_, _| {});
    Ok(())
}
