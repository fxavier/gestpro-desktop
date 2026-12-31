package mz.gestpro.contratos;

import java.util.OptionalInt;
import java.util.Set;

/** O que a Instalação tem direito a usar neste momento. Desktop: Licença. SaaS: subscrição. */
public interface DireitoAosModulos {
    Direito actual();

    /** {@code PROVISORIA}: vale por uns dias o direito da Instalação anterior, depois de repor uma cópia noutro computador. */
    enum Situacao { VALIDA, TOLERANCIA, PROVISORIA, LEITURA }

    /**
     * @param modulos     com direito, sem o Núcleo; vazio em {@link Situacao#LEITURA}
     * @param utilizadores limite de utilizadores activos; vazio = sem limite. Em {@link Situacao#LEITURA} é
     *                    sempre vazio e não significa nada, porque não se pode acrescentar ninguém
     * @param armazens    limite de armazéns activos, com as mesmas regras
     * @param postos      limite de Postos activos; vazio = sem limite. Vale também em {@link Situacao#LEITURA}, onde
     *                    se continua a emparelhar: é então o da última Licença verificável, ou 1 sem nenhuma
     */
    record Direito(Situacao situacao, Set<Modulo> modulos, OptionalInt utilizadores, OptionalInt armazens, OptionalInt postos) {
        public Direito {
            modulos = Set.copyOf(modulos);
            if (situacao == Situacao.LEITURA && (!modulos.isEmpty() || utilizadores.isPresent() || armazens.isPresent()))
                throw new IllegalArgumentException("Em Leitura não há direito a módulos nem limite de utilizadores ou armazéns");
        }
    }
}
