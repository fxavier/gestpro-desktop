//! Reconhece o servidor só pela chave pública do certificado.

use std::sync::Arc;

use rustls::client::Resumption;
use rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use rustls::crypto::{
    CryptoProvider, WebPkiSupportedAlgorithms, ring, verify_tls12_signature, verify_tls13_signature,
};
use rustls::pki_types::{CertificateDer, ServerName, UnixTime};
use rustls::server::ParsedCertificate;
use rustls::{CertificateError, ClientConfig, DigitallySignedStruct, Error, SignatureScheme};
use sha2::{Digest, Sha256};

/// SHA-256 do SubjectPublicKeyInfo.
pub type Impressao = [u8; 32];

#[derive(Debug)]
struct CertificadoFixado {
    impressao: Impressao,
    algoritmos: WebPkiSupportedAlgorithms,
}

// O rustls desaconselha o `ring` só por não ter algoritmos pós-quânticos. É a dependência escolhida.
#[expect(deprecated)]
fn criptografia() -> CryptoProvider {
    ring::default_provider()
}

/// Enche com bytes aleatórios do sistema. `None` se ele não os der.
pub fn acaso(bytes: &mut [u8]) -> Option<()> {
    criptografia().secure_random.fill(bytes).ok()
}

pub fn configurar_tls(impressao: Impressao) -> ClientConfig {
    let criptografia = criptografia();
    let verificador = CertificadoFixado {
        impressao,
        algoritmos: criptografia.signature_verification_algorithms,
    };
    let mut configuracao = ClientConfig::builder_with_provider(Arc::new(criptografia))
        .with_safe_default_protocol_versions()
        .expect("o ring suporta TLS 1.2 e 1.3")
        .dangerous()
        .with_custom_certificate_verifier(Arc::new(verificador))
        .with_no_client_auth();
    // Retomar uma sessão dispensaria o certificado: assim a chave é provada em cada ligação.
    configuracao.resumption = Resumption::disabled();
    configuracao
}

impl ServerCertVerifier for CertificadoFixado {
    /// A cadeia, o nome e a validade não contam: é a própria Instalação que cria o certificado.
    fn verify_server_cert(
        &self,
        certificado: &CertificateDer<'_>,
        _intermedios: &[CertificateDer<'_>],
        _nome: &ServerName<'_>,
        _ocsp: &[u8],
        _agora: UnixTime,
    ) -> Result<ServerCertVerified, Error> {
        // O mesmo leitor que verifica a assinatura, para os dois verem sempre a mesma chave.
        let chave = ParsedCertificate::try_from(certificado)?.subject_public_key_info();
        if Impressao::from(Sha256::digest(&chave)) == self.impressao {
            Ok(ServerCertVerified::assertion())
        } else {
            Err(CertificateError::ApplicationVerificationFailure.into())
        }
    }

    fn verify_tls12_signature(
        &self,
        mensagem: &[u8],
        certificado: &CertificateDer<'_>,
        assinatura: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, Error> {
        verify_tls12_signature(mensagem, certificado, assinatura, &self.algoritmos)
    }

    fn verify_tls13_signature(
        &self,
        mensagem: &[u8],
        certificado: &CertificateDer<'_>,
        assinatura: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, Error> {
        verify_tls13_signature(mensagem, certificado, assinatura, &self.algoritmos)
    }

    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        self.algoritmos.supported_schemes()
    }
}

/// Se a ligação falhou por causa do certificado, e não da rede.
pub fn e_do_certificado(erro: &(dyn std::error::Error + 'static)) -> bool {
    if let Some(tls) = erro.downcast_ref::<Error>() {
        return matches!(tls, Error::InvalidCertificate(_));
    }
    // O `source` de um io::Error salta o erro que ele embrulha.
    let interior = match erro.downcast_ref::<std::io::Error>() {
        Some(io) => io
            .get_ref()
            .map(|e| e as &(dyn std::error::Error + 'static)),
        None => erro.source(),
    };
    interior.is_some_and(e_do_certificado)
}
