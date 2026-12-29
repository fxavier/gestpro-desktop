//! Cliente nativo: ligação ao servidor e nada mais. Nenhuma regra de negócio vive aqui.

mod certificado;
pub mod ligacao;

pub fn executar() -> tauri::Result<()> {
    tauri::Builder::default().run(tauri::generate_context!())
}
