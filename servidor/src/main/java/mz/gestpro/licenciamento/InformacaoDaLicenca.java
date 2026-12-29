package mz.gestpro.licenciamento;

import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import mz.gestpro.contratos.DireitoAosModulos.Situacao;

/**
 * O que a API mostra da Licença, menos {@code excedida}, que é do ponto único.
 *
 * @param motivo        porque não há licença verificável; presente se e só se {@code licenca} está vazia
 * @param licenca       presente mesmo depois de expirada
 * @param diasRestantes até {@code validaAte} ou, em Tolerância, até {@code toleranciaAte}, em períodos de 24 h
 *                      arredondados para cima; vazio em Leitura. É daqui que saem os avisos de 30, 15 e 7 dias
 *                      e os diários da Tolerância
 */
public record InformacaoDaLicenca(Situacao situacao, boolean relogioRecuado, Optional<Motivo> motivo, Optional<Dados> licenca, OptionalInt diasRestantes) {
    public enum Motivo { SEM_FICHEIRO, FICHEIRO_RECUSADO }

    public record Dados(int revisao, String cliente, Instant validaAte, Instant toleranciaAte, Limites limites) {}

    /** {@code null} = sem limite. */
    public record Limites(Integer utilizadores, Integer postos, Integer armazens) {}
}
