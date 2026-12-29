package mz.gestpro.contratos;

import java.util.OptionalInt;
import java.util.Set;

/** O que a Instalação tem direito a usar neste momento. Desktop: Licença. SaaS: subscrição. */
public interface DireitoAosModulos {
    Direito actual();

    enum Situacao { VALIDA, TOLERANCIA, LEITURA }

    /**
     * @param modulos     com direito, sem o Núcleo; vazio em {@link Situacao#LEITURA}
     * @param utilizadores limite de utilizadores activos; vazio = sem limite. Em {@link Situacao#LEITURA} é
     *                    sempre vazio e não significa nada, porque não se pode acrescentar ninguém
     */
    record Direito(Situacao situacao, Set<Modulo> modulos, OptionalInt utilizadores) {
        public Direito {
            modulos = Set.copyOf(modulos);
            if (situacao == Situacao.LEITURA && (!modulos.isEmpty() || utilizadores.isPresent()))
                throw new IllegalArgumentException("Em Leitura não há direito a módulos nem limite");
        }
    }
}
