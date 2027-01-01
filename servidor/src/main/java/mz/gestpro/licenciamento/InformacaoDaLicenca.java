package mz.gestpro.licenciamento;

import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import mz.gestpro.contratos.DireitoAosModulos.Situacao;

/**
 * O que a API mostra da Licença, menos {@code excedida}, que é do ponto único.
 *
 * @param motivo        porque não há licença verificável; presente se e só se {@code licenca} está vazia
 * @param licenca       presente mesmo depois de expirada. No Período provisório é a da Instalação anterior
 * @param diasRestantes até {@code validaAte}, em Tolerância até {@code toleranciaAte}, no Período provisório até ao fim dele, em períodos de 24 h
 *                      arredondados para cima; vazio em Leitura. É daqui que saem os avisos de 30, 15 e 7 dias
 *                      e os diários da Tolerância
 * @param provisorio    só num computador novo, com a Licença do anterior e enquanto não houve uma desta Instalação
 */
public record InformacaoDaLicenca(Situacao situacao, boolean relogioRecuado, Optional<Motivo> motivo, Optional<Dados> licenca, OptionalInt diasRestantes,
    Optional<Provisorio> provisorio) {
    public enum Motivo { SEM_FICHEIRO, FICHEIRO_RECUSADO }

    /** @param ate o fim, já passado se terminou; por iniciar, o que teria se começasse agora */
    public record Provisorio(boolean porIniciar, Instant ate) {}

    public record Dados(int revisao, String cliente, Instant validaAte, Instant toleranciaAte, Limites limites) {}

    /** {@code null} = sem limite. */
    public record Limites(Integer utilizadores, Integer postos, Integer armazens) {}
}
