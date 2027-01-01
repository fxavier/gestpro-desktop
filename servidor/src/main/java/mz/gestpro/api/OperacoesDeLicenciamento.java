package mz.gestpro.api;

import java.util.Map;
import mz.gestpro.contratos.Auditoria;
import static mz.gestpro.contratos.Operacao.Classe.CONSULTA;
import static mz.gestpro.contratos.Operacao.Classe.ESCRITA;
import static mz.gestpro.contratos.Operacao.Classe.MANUTENCAO;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import mz.gestpro.contratos.ArmazensActivos;
import mz.gestpro.contratos.DireitoAosModulos.Situacao;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.contratos.Modulo;
import mz.gestpro.contratos.Operacao;
import mz.gestpro.contratos.UtilizadorAutenticado;
import mz.gestpro.contratos.UtilizadoresActivos;
import mz.gestpro.identidade.Postos;
import mz.gestpro.licenciamento.EstadoDoModulo;
import mz.gestpro.licenciamento.InformacaoDaLicenca;
import mz.gestpro.licenciamento.InformacaoDaLicenca.Limites;
import mz.gestpro.licenciamento.InformacaoDaLicenca.Motivo;
import mz.gestpro.licenciamento.InformacaoDaLicenca.Provisorio;
import mz.gestpro.licenciamento.LicencaDaInstalacao;
import mz.gestpro.licenciamento.ModulosDaInstalacao;
import mz.gestpro.licenciamento.RelogioDaInstalacao;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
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
@RequestMapping("/api/v1")
class OperacoesDeLicenciamento {
    record EstadoDeUmModulo(Modulo codigo, String nome, EstadoDoModulo estado, boolean licenciado, List<Modulo> dependeDe) {}

    record PedidoDeLicenca(int versao, String id, String chavePublica) {}

    record FicheiroAssinado(@NotNull(message = "É obrigatório.") @Size(max = 20_000, message = "É demasiado grande.") String ficheiro) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Licenca(Situacao situacao, boolean relogioRecuado, boolean excedida, Motivo motivo, Integer revisao, String cliente,
        Instant validaAte, Instant toleranciaAte, Integer diasRestantes, Limites limites, Provisorio periodoProvisorio) {}

    private final LicencaDaInstalacao licenca;
    private final ModulosDaInstalacao modulos;
    private final RelogioDaInstalacao relogio;
    private final IdentidadeDaInstalacao instalacao;
    private final UtilizadoresActivos utilizadores;
    private final Postos postos;
    private final ArmazensActivos armazens;
    private final Auditoria auditoria;

    OperacoesDeLicenciamento(LicencaDaInstalacao licenca, ModulosDaInstalacao modulos, RelogioDaInstalacao relogio,
            IdentidadeDaInstalacao instalacao, UtilizadoresActivos utilizadores, Postos postos, ArmazensActivos armazens,
            Auditoria auditoria) {
        this.licenca = licenca;
        this.modulos = modulos;
        this.relogio = relogio;
        this.instalacao = instalacao;
        this.utilizadores = utilizadores;
        this.postos = postos;
        this.armazens = armazens;
        this.auditoria = auditoria;
    }

    @GetMapping("/modulos")
    @Operacao(classe = CONSULTA, modulo = Modulo.NUCLEO, porPin = true)
    List<EstadoDeUmModulo> listarModulos() {
        return modulos.listar().stream()
            .map(m -> new EstadoDeUmModulo(m.codigo(), m.codigo().nome(), m.estado(), m.licenciado(), m.codigo().dependeDe())).toList();
    }

    @PutMapping("/modulos/{codigo}/ligacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = Modulo.NUCLEO, permissao = "core_tenancy:modulos:configurar")
    void ligarModulo(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable Modulo codigo) {
        if (modulos.ligar(codigo)) auditoria.registar("modulo_desligado", codigo.name(), "LIGAR", Map.of("ligado", false), Map.of("ligado", true), autor.id());
    }

    @DeleteMapping("/modulos/{codigo}/ligacao")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = ESCRITA, modulo = Modulo.NUCLEO, permissao = "core_tenancy:modulos:configurar")
    void desligarModulo(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @PathVariable Modulo codigo) {
        if (modulos.desligar(codigo, autor.id())) auditoria.registar("modulo_desligado", codigo.name(), "DESLIGAR", Map.of("ligado", true), Map.of("ligado", false), autor.id());
    }

    @GetMapping("/instalacao")
    @Operacao(classe = CONSULTA, modulo = Modulo.NUCLEO, permissao = "core_tenancy:ver")
    PedidoDeLicenca consultarInstalacao() {
        return new PedidoDeLicenca(1, instalacao.id(), Base64.getEncoder().encodeToString(instalacao.chavePublica()));
    }

    @GetMapping("/licenca")
    @Operacao(classe = CONSULTA, modulo = Modulo.NUCLEO, porPin = true)
    Licenca consultarLicenca() {
        return paraFora(licenca.consultar());
    }

    @PutMapping("/licenca")
    @Operacao(classe = MANUTENCAO, modulo = Modulo.NUCLEO, permissao = "core_tenancy:configurar")
    Licenca importarLicenca(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody FicheiroAssinado p) {
        var importada = licenca.importar(p.ficheiro());
        var dados = importada.licenca().orElseThrow();
        // Do ficheiro, só a Revisão e a validade: o resto é de quem a comprou.
        auditoria.registar("licenca_revisao", String.valueOf(dados.revisao()), "IMPORTAR", Map.of(), Map.of("revisao", dados.revisao(), "validaAte", dados.validaAte().toString()), autor.id());
        return paraFora(importada);
    }

    @PostMapping("/licenca/periodo-provisorio")
    @ResponseStatus(HttpStatus.CREATED)
    @Operacao(classe = MANUTENCAO, modulo = Modulo.NUCLEO, permissao = "core_tenancy:configurar")
    Licenca iniciarPeriodoProvisorio(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor) {
        var i = licenca.iniciarPeriodoProvisorio(autor.id());
        var revisao = i.licenca().orElseThrow().revisao();
        auditoria.registar("periodo_provisorio", String.valueOf(revisao), "INICIAR", Map.of(), Map.of("revisao", revisao, "ate", i.provisorio().orElseThrow().ate().toString()), autor.id());
        return paraFora(i);
    }

    @PutMapping("/licenca/desbloqueio")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operacao(classe = MANUTENCAO, modulo = Modulo.NUCLEO, permissao = "core_tenancy:configurar")
    void importarDesbloqueio(@RequestAttribute(UtilizadorAutenticado.ATRIBUTO) UtilizadorAutenticado autor, @Valid @RequestBody FicheiroAssinado p) {
        var instante = relogio.desbloquear(p.ficheiro());
        auditoria.registar("relogio", "relogio", "DESBLOQUEAR", Map.of(), Map.of("instante", instante.toString()), autor.id());
    }

    private Licenca paraFora(InformacaoDaLicenca i) {
        var dias = i.diasRestantes().isPresent() ? i.diasRestantes().getAsInt() : null;
        var provisorio = i.provisorio().orElse(null);
        if (i.licenca().isEmpty())
            return new Licenca(i.situacao(), i.relogioRecuado(), false, i.motivo().orElse(null), null, null, null, null, dias, null, provisorio);
        var l = i.licenca().get();
        var excedida = i.situacao() != Situacao.LEITURA
            && (acima(utilizadores.contar(), l.limites().utilizadores()) || acima(postos.contar(), l.limites().postos())
                || acima(armazens.contar(), l.limites().armazens()));
        return new Licenca(i.situacao(), i.relogioRecuado(), excedida, null, l.revisao(), l.cliente(), l.validaAte(), l.toleranciaAte(), dias, l.limites(), provisorio);
    }

    private static boolean acima(int activos, Integer limite) {
        return limite != null && activos > limite;
    }
}
