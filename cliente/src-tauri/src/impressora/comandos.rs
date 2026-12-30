//! Os comandos da impressora. Esperam por rede e por processos, por isso correm fora da janela e
//! fora das tarefas que falam com o servidor.

use serde_json::Value;
use tauri::{AppHandle, Manager, Runtime};

use super::{Entrega, Estado, Falha, Impressora, Impressoras};

async fn a_parte<R: Runtime, T: Send + 'static>(
    app: AppHandle<R>,
    trabalho: impl FnOnce(&Impressoras) -> T + Send + 'static,
) -> T {
    tauri::async_runtime::spawn_blocking(move || trabalho(&app.state::<Impressoras>()))
        .await
        .expect("o trabalho da impressora não entra em pânico")
}

#[tauri::command]
pub async fn listar_impressoras<R: Runtime>(app: AppHandle<R>) -> Vec<String> {
    a_parte(app, Impressoras::listar).await
}

#[tauri::command]
pub async fn obter_impressora<R: Runtime>(app: AppHandle<R>) -> Option<Impressora> {
    a_parte(app, Impressoras::obter).await
}

#[tauri::command]
pub async fn definir_impressora<R: Runtime>(
    app: AppHandle<R>,
    impressora: Value,
) -> Result<(), Falha> {
    a_parte(app, |impressoras| impressoras.definir(impressora)).await
}

#[tauri::command]
pub async fn estado_impressora<R: Runtime>(app: AppHandle<R>) -> Result<Estado, Falha> {
    a_parte(app, Impressoras::estado).await
}

#[tauri::command]
pub async fn imprimir<R: Runtime>(app: AppHandle<R>, conteudo: String) -> Result<Entrega, Falha> {
    a_parte(app, move |impressoras| impressoras.imprimir(&conteudo)).await
}
