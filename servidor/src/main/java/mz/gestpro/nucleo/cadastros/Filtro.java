package mz.gestpro.nucleo.cadastros;

import jakarta.validation.constraints.Pattern;

/** Os parâmetros das listas. A página vem em texto para um valor errado ter a mensagem daqui. */
record Filtro(
    @Pattern(regexp = Campos.ATE_100, message = "No máximo 100 caracteres, sem o carácter nulo.") String pesquisa,
    @Pattern(regexp = "100000|[0-9]{1,5}", message = "Tem de ser um número de 0 a 100000.") String pagina) {

    Filtro {
        pesquisa = Campos.aparar(pesquisa);
    }

    int numero() {
        return pagina == null ? 0 : Integer.parseInt(pagina);
    }
}
