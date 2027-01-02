package mz.gestpro.compras;

import static mz.gestpro.compras.Campos.*;
import static mz.gestpro.contratos.Modulo.COMPRAS;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Pessoas;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/compras")
class OperacoesDeCircuitos {
    private static final String CONFIGURAR = "compras:configurar", SEM_NIVEIS = "Tem de ter pelo menos um nível.";

    record NivelDoCircuito(@NotNull(message = FALTA) @Min(value = 1, message = "Começa em 1.") Integer nivel, @NotNull(message = FALTA) @Pattern(regexp = DE_1_A_100, message = DE_1_A_100_INVALIDO) String nome,
        @NotNull(message = FALTA) @Pattern(regexp = PRECO, message = PRECO_INVALIDO) String minimo, @NotNull(message = FALTA) @Pattern(regexp = PRECO, message = PRECO_INVALIDO) String maximo,
        @NotNull(message = FALTA) Quorum quorum, @NotEmpty(message = "Tem de ter pelo menos um aprovador.") List<@NotNull(message = FALTA) UUID> aprovadores) {

        NivelDoCircuito {
            nome = aparar(nome);
        }

        private Circuitos.Nivel lido() {
            semRepetir(aprovadores);
            var n = new Circuitos.Nivel(nivel, nome, dinheiro(minimo), dinheiro(maximo), quorum, Set.copyOf(aprovadores));
            if (n.maximo().compareTo(n.minimo()) <= 0) throw new Recusa(CodigoErro.PEDIDO_INVALIDO);
            return n;
        }

        static List<Circuitos.Nivel> lidos(List<NivelDoCircuito> niveis) {
            semRepetir(niveis.stream().map(NivelDoCircuito::nivel).toList());
            return niveis.stream().map(NivelDoCircuito::lido).toList();
        }
    }

    record NovoCircuito(@NotNull(message = FALTA) UUID id, @NotNull(message = FALTA) Aprovavel tipo, @NotNull(message = FALTA) @Pattern(regexp = DE_1_A_100, message = DE_1_A_100_INVALIDO) String nome,
        @NotNull(message = FALTA) Boolean activo, @NotEmpty(message = SEM_NIVEIS) List<@NotNull(message = FALTA) @Valid NivelDoCircuito> niveis) {

        NovoCircuito {
            nome = aparar(nome);
        }
    }

    record DadosDoCircuito(@NotNull(message = FALTA) @Pattern(regexp = DE_1_A_100, message = DE_1_A_100_INVALIDO) String nome, @NotNull(message = FALTA) Boolean activo,
        @NotEmpty(message = SEM_NIVEIS) List<@NotNull(message = FALTA) @Valid NivelDoCircuito> niveis) {

        DadosDoCircuito {
            nome = aparar(nome);
        }
    }

    record Activacao(@NotNull(message = FALTA) Boolean activo) {}

    private final Circuitos circuitos;

    OperacoesDeCircuitos(Circuitos circuitos) {
        this.circuitos = circuitos;
    }

    @GetMapping("/circuitos")
    @Operacao(classe = CONSULTA, modulo = COMPRAS, permissao = CONFIGURAR)
    List<Circuitos.Circuito> listarCircuitos() {
        return circuitos.listar();
    }

    @PostMapping("/circuitos")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = CONFIGURAR)
    Circuitos.Circuito criarCircuito(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody NovoCircuito p) {
        return circuitos.criar(p.id(), p.tipo(), new Circuitos.Dados(p.nome(), p.activo(), NivelDoCircuito.lidos(p.niveis())), autor.id());
    }

    @PutMapping("/circuitos/{id}")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = CONFIGURAR)
    Circuitos.Circuito alterarCircuito(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody DadosDoCircuito p) {
        return circuitos.alterar(id, new Circuitos.Dados(p.nome(), p.activo(), NivelDoCircuito.lidos(p.niveis())), autor.id());
    }

    @PostMapping("/circuitos/{id}/activacao")
    @Operacao(classe = ESCRITA, modulo = COMPRAS, permissao = CONFIGURAR)
    Circuitos.Circuito activarCircuito(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @Valid @RequestBody Activacao p) {
        return circuitos.activar(id, p.activo(), autor.id());
    }

    @GetMapping("/aprovadores")
    @Operacao(classe = CONSULTA, modulo = COMPRAS, permissao = CONFIGURAR)
    List<Pessoas.Pessoa> listarAprovadores() {
        return circuitos.aprovadores();
    }
}
