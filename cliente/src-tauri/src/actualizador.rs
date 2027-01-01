//! ENSAIO descartável: a actualização do Posto pelo plugin oficial, com o certificado fixado.

use std::future::poll_fn;
use std::pin::pin;
use std::sync::atomic::{AtomicU64, Ordering};
use std::task::Poll;
use std::time::Duration;

use reqwest::redirect::Policy;
use tauri::{Manager, Runtime};
use tauri_plugin_updater::{Error, Update, UpdaterBuilder, UpdaterExt};

use crate::certificado::{configurar_tls, e_do_certificado};
use crate::ligacao::{Ligacao, ler_impressao};

const CAMINHO: &str = "/api/v1/postos/actualizacao?sistema={{target}}&arquitectura={{arch}}&formato={{bundle_type}}&versao={{current_version}}";

#[derive(Debug)]
pub enum Recusa {
    Certificado,
    Grande,
    Plugin(Error),
}

impl From<Error> for Recusa {
    fn from(erro: Error) -> Self {
        match &erro {
            Error::Reqwest(rede) if e_do_certificado(rede) => Self::Certificado,
            _ => Self::Plugin(erro),
        }
    }
}

/// `parado` é o máximo sem chegar um octeto: uma rede lenta mas viva não é cortada.
pub fn preparar<R: Runtime>(
    app: &impl Manager<R>,
    ligacao: &Ligacao,
    parado: Duration,
) -> UpdaterBuilder {
    let (_, impressao) = ler_impressao(&ligacao.impressao_digital).expect("impressão válida");
    let endereco = format!("{}{CAMINHO}", ligacao.endereco);
    app.updater_builder()
        .endpoints(vec![endereco.parse().expect("endereço válido")])
        .expect("https")
        .configure_client(move |http| {
            http.tls_backend_preconfigured(configurar_tls(impressao))
                .https_only(true)
                .no_proxy()
                .redirect(Policy::none())
                .connect_timeout(Duration::from_secs(5))
                .read_timeout(parado)
        })
}

pub async fn procurar(builder: UpdaterBuilder) -> Result<Option<Update>, Recusa> {
    Ok(builder.build()?.check().await?)
}

/// O plugin não limita o tamanho e junta tudo em memória: larga-se a descarga quando passa do máximo.
pub async fn descarregar(update: &Update, maximo: u64) -> Result<Vec<u8>, Recusa> {
    let recebidos = AtomicU64::new(0);
    let mut descarga = pin!(update.download(
        |bloco, anunciado| {
            let ate_agora = recebidos.fetch_add(bloco as u64, Ordering::Relaxed) + bloco as u64;
            recebidos.store(ate_agora.max(anunciado.unwrap_or(0)), Ordering::Relaxed);
        },
        || {},
    ));
    poll_fn(|cx| match descarga.as_mut().poll(cx) {
        Poll::Ready(fim) => Poll::Ready(fim.map_err(Recusa::from)),
        Poll::Pending if recebidos.load(Ordering::Relaxed) > maximo => {
            Poll::Ready(Err(Recusa::Grande))
        }
        Poll::Pending => Poll::Pending,
    })
    .await
}

/// Só no CI: se houver `ensaio.json` na pasta da aplicação, actualiza sozinha e escreve o que aconteceu ao lado.
pub fn ensaiar(app: &tauri::AppHandle) {
    use std::io::Write;
    let Ok(pasta) = app.path().app_local_data_dir() else {
        return;
    };
    let Some(ligacao) = std::fs::read(pasta.join("ensaio.json"))
        .ok()
        .and_then(|lido| serde_json::from_slice::<Ligacao>(&lido).ok())
    else {
        return;
    };
    let escrever = move |linha: String| {
        if let Ok(mut f) = std::fs::OpenOptions::new()
            .create(true)
            .append(true)
            .open(pasta.join("ensaio.log"))
        {
            let _ = writeln!(f, "{linha}");
        }
    };
    let app = app.clone();
    tauri::async_runtime::spawn(async move {
        escrever(format!(
            "ARRANQUE versao={} pacote={:?} pid={}",
            app.package_info().version,
            tauri::utils::platform::bundle_type(),
            std::process::id()
        ));
        #[cfg(windows)]
        if let Ok(grupos) = std::process::Command::new("whoami").arg("/groups").output() {
            let nivel = String::from_utf8_lossy(&grupos.stdout)
                .lines()
                .find_map(|l| l.split_whitespace().find(|p| p.starts_with("S-1-16-")))
                .map(str::to_owned);
            escrever(format!("NIVEL {nivel:?} (8192 médio, 12288 elevado)"));
        }
        let builder = preparar(&app, &ligacao, Duration::from_secs(30));
        let update = match procurar(builder).await {
            Ok(Some(update)) => update,
            Ok(None) => return escrever("SEM_ACTUALIZACAO".to_owned()),
            Err(erro) => return escrever(format!("ERRO_PROCURAR {erro:?}")),
        };
        let pacote = match descarregar(&update, 1_000_000_000).await {
            Ok(pacote) => pacote,
            Err(erro) => return escrever(format!("ERRO_DESCARREGAR {erro:?}")),
        };
        escrever(format!(
            "A_INSTALAR {} octetos={}",
            update.version,
            pacote.len()
        ));
        // Em Windows, se correr bem, não volta daqui.
        match update.install(pacote) {
            Ok(()) => {
                escrever("INSTALADO".to_owned());
                app.restart();
            }
            Err(erro) => escrever(format!("ERRO_INSTALAR {erro:?}")),
        }
        std::thread::sleep(Duration::from_secs(3));
        escrever("CONTINUA_ABERTA".to_owned());
    });
}
