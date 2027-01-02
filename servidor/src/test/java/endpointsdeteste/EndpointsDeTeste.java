package endpointsdeteste;

import static mz.gestpro.contratos.Operacao.Classe.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import mz.gestpro.contratos.Auditoria;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Impedimento;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.identidade.Utilizadores;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Só existem nos testes: um par por módulo vendido, uma emissão e um encerramento, atrás do ponto único verdadeiro.
 * Fora do pacote do servidor para só entrarem onde são importados.
 */
public class EndpointsDeTeste {
    private EndpointsDeTeste() {}

    @RestController
    @RequestMapping("/api/v1/teste")
    public static class ModulosDeTeste {
        @GetMapping("/FATURACAO") @Operacao(classe = CONSULTA, modulo = Modulo.FATURACAO) void c1() {}
        @PostMapping("/FATURACAO") @Operacao(classe = ESCRITA, modulo = Modulo.FATURACAO) void e1() {}
        @GetMapping("/INVENTARIO") @Operacao(classe = CONSULTA, modulo = Modulo.INVENTARIO) void c2() {}
        @PostMapping("/INVENTARIO") @Operacao(classe = ESCRITA, modulo = Modulo.INVENTARIO) void e2() {}
        @GetMapping("/ATIVOS") @Operacao(classe = CONSULTA, modulo = Modulo.ATIVOS) void c3() {}
        @PostMapping("/ATIVOS") @Operacao(classe = ESCRITA, modulo = Modulo.ATIVOS) void e3() {}
        @GetMapping("/CAIXA") @Operacao(classe = CONSULTA, modulo = Modulo.CAIXA) void c4() {}
        @PostMapping("/CAIXA") @Operacao(classe = ESCRITA, modulo = Modulo.CAIXA) void e4() {}
        @GetMapping("/VENDAS_POS") @Operacao(classe = CONSULTA, modulo = Modulo.VENDAS_POS) void c5() {}
        @PostMapping("/VENDAS_POS") @Operacao(classe = ESCRITA, modulo = Modulo.VENDAS_POS) void e5() {}
        @GetMapping("/COMPRAS") @Operacao(classe = CONSULTA, modulo = Modulo.COMPRAS) void c6() {}
        @PostMapping("/COMPRAS") @Operacao(classe = ESCRITA, modulo = Modulo.COMPRAS) void e6() {}
        @GetMapping("/SERVICOS") @Operacao(classe = CONSULTA, modulo = Modulo.SERVICOS) void c7() {}
        @PostMapping("/SERVICOS") @Operacao(classe = ESCRITA, modulo = Modulo.SERVICOS) void e7() {}
        @GetMapping("/TESOURARIA") @Operacao(classe = CONSULTA, modulo = Modulo.TESOURARIA) void c8() {}
        @PostMapping("/TESOURARIA") @Operacao(classe = ESCRITA, modulo = Modulo.TESOURARIA) void e8() {}
        @GetMapping("/RH") @Operacao(classe = CONSULTA, modulo = Modulo.RH) void c9() {}
        @PostMapping("/RH") @Operacao(classe = ESCRITA, modulo = Modulo.RH) void e9() {}
        @GetMapping("/PROJETOS") @Operacao(classe = CONSULTA, modulo = Modulo.PROJETOS) void c10() {}
        @PostMapping("/PROJETOS") @Operacao(classe = ESCRITA, modulo = Modulo.PROJETOS) void e10() {}
        @GetMapping("/PRODUCAO") @Operacao(classe = CONSULTA, modulo = Modulo.PRODUCAO) void c11() {}
        @PostMapping("/PRODUCAO") @Operacao(classe = ESCRITA, modulo = Modulo.PRODUCAO) void e11() {}
        @GetMapping("/TRANSPORTE") @Operacao(classe = CONSULTA, modulo = Modulo.TRANSPORTE) void c12() {}
        @PostMapping("/TRANSPORTE") @Operacao(classe = ESCRITA, modulo = Modulo.TRANSPORTE) void e12() {}
        @GetMapping("/TICKETS") @Operacao(classe = CONSULTA, modulo = Modulo.TICKETS) void c13() {}
        @PostMapping("/TICKETS") @Operacao(classe = ESCRITA, modulo = Modulo.TICKETS) void e13() {}
        @GetMapping("/ANALYTICS") @Operacao(classe = CONSULTA, modulo = Modulo.ANALYTICS) void c14() {}
        @PostMapping("/ANALYTICS") @Operacao(classe = ESCRITA, modulo = Modulo.ANALYTICS) void e14() {}
        @PostMapping("/emissao") @Operacao(classe = EMISSAO, modulo = Modulo.FATURACAO, permissao = "faturacao:fatura:emitir") void emissao() {}
        @PostMapping("/encerramento") @Operacao(classe = ENCERRAMENTO, modulo = Modulo.RH) void encerramento() {}
        @PostMapping("/permissao") @Operacao(classe = ESCRITA, modulo = Modulo.RH, permissao = "nao:existe") void permissao() {}
    }

    @RestController
    @RequestMapping("/api/v1/teste")
    public static class TransaccoesDeTeste {
        public final AtomicReference<Boolean> dentro = new AtomicReference<>();
        private final Utilizadores utilizadores;

        public TransaccoesDeTeste(Utilizadores utilizadores) {
            this.utilizadores = utilizadores;
        }

        @PostMapping("/grava-e-recusa")
        @Operacao(classe = ESCRITA, modulo = Modulo.NUCLEO)
        void gravaERecusa(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor) {
            dentro.set(TransactionSynchronizationManager.isActualTransactionActive());
            utilizadores.criar(autor.id(), "desfeito", "Desfeito", "palavra-passe boa", java.util.Set.of("OPERADOR"));
            throw new Recusa(CodigoErro.NAO_ENCONTRADO);
        }

        @PostMapping("/impedimentos")
        @Operacao(classe = ESCRITA, modulo = Modulo.NUCLEO)
        void impedimentos() {
            throw new Recusa(List.of(new Impedimento("IVA_POR_APURAR", Map.of()),
                new Impedimento("CAIXA_ABERTO", Map.of("terminais", List.of(Map.of("id", "1", "nome", "Balcão"))))));
        }

        @GetMapping("/sem-declaracao")
        void semDeclaracao() {
            dentro.set(true);
        }

        @GetMapping("/rebenta")
        @Operacao(classe = CONSULTA, modulo = Modulo.NUCLEO)
        void rebenta() {
            throw new IllegalArgumentException("segredo interno");
        }
    }

    /** Faz o que a devolução de uma venda fará: exige ao operador, ou a quem o aprovou, mais do que a operação pede. */
    @RestController
    @RequestMapping("/api/v1/teste/aprovacoes")
    public static class AprovacoesDeTeste {
        private final Auditoria auditoria;

        public AprovacoesDeTeste(Auditoria auditoria) {
            this.auditoria = auditoria;
        }

        @PostMapping("/{id}")
        @Operacao(classe = ESCRITA, modulo = Modulo.VENDAS_POS, permissao = "pos:operar", porPin = true, aprovavel = true)
        void anular(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable UUID id, @RequestParam(defaultValue = "false") boolean falhar) {
            var aprovador = autor.exigir("vendas:cancelar");
            auditoria.registar("teste", id.toString(), "ANULADO", Map.of(), Map.of("aprovadaPor", aprovador.map(UUID::toString).orElse("")), autor.id());
            if (falhar) throw new Recusa(CodigoErro.NAO_ENCONTRADO);
        }
    }
}
