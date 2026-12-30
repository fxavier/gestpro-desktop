package mz.gestpro.contratos;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * O que o ponto único precisa de saber de cada operação da API. Um método de controlador sem isto nunca responde.
 * Os nomes seguem os campos {@code x-*} do contrato api-v1.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Operacao {
    Classe classe();

    /** Sem valor por omissão: esquecê-lo num módulo vendido saltaria a verificação do direito. */
    Modulo modulo();

    /** Vazia: basta a sessão. */
    String permissao() default "";

    /** Dispensa a sessão. Só para o que se faz antes de entrar. */
    boolean publica() default false;

    /** Dispensa o Posto emparelhado. Só para o que se faz antes de haver Posto. */
    boolean semPosto() default false;

    /** Também passa numa sessão aberta por PIN. */
    boolean porPin() default false;

    /** Aceita a aprovação de um supervisor no mesmo pedido: ver {@link UtilizadorAutenticado#exigir}. */
    boolean aprovavel() default false;

    /** O serviço é dono da sua transacção, porque grava mesmo quando recusa. */
    boolean transaccaoPropria() default false;

    /** Decide o que passa em Leitura e com o relógio recuado. */
    enum Classe {
        CONSULTA, MANUTENCAO, ENCERRAMENTO, ESCRITA, EMISSAO;

        public boolean passaEmLeitura() {
            return this != ESCRITA && this != EMISSAO;
        }
    }
}
