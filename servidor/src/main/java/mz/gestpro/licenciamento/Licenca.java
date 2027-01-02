package mz.gestpro.licenciamento;

import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.DireitoAosModulos.Situacao;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.TipoDaLicenca.Tipo;
import mz.gestpro.licenciamento.InformacaoDaLicenca.Limites;

/** Uma licença já verificada. É desta Instalação, menos no {@link PeriodoProvisorio}. A edição fica de fora: nenhuma decisão a usa. */
record Licenca(String jws, String instalacao, UUID id, int revisao, Tipo tipo, String cliente, String nuit, Set<Modulo> modulos, Limites limites, Instant emitidaEm, Instant validaAte) {
    static final Duration TOLERANCIA = Duration.ofHours(15 * 24);

    Instant toleranciaAte() {
        return validaAte.plus(TOLERANCIA);
    }

    /** Os dois limites ainda contam: «agora ≤ validaAte» é VALIDA. */
    Situacao situacao(Instant agora) {
        return !agora.isAfter(validaAte) ? Situacao.VALIDA : !agora.isAfter(toleranciaAte()) ? Situacao.TOLERANCIA : Situacao.LEITURA;
    }
}
