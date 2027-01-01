package mz.gestpro.licenciamento;

import java.util.LinkedHashMap;
import mz.gestpro.contratos.SeccaoDoDiagnostico;
import org.springframework.stereotype.Component;

/** A situação da licença e dos módulos, sem o que a licença diz de quem a comprou. */
@Component
class DiagnosticoDaLicenca implements SeccaoDoDiagnostico {
    private final LicencaDaInstalacao licenca;
    private final ModulosDaInstalacao modulos;

    DiagnosticoDaLicenca(LicencaDaInstalacao licenca, ModulosDaInstalacao modulos) {
        this.licenca = licenca;
        this.modulos = modulos;
    }

    @Override
    public String ficheiro() {
        return "licenca.json";
    }

    @Override
    public Object conteudo() {
        var i = licenca.consultar();
        var conteudo = new LinkedHashMap<String, Object>();
        conteudo.put("situacao", i.situacao());
        conteudo.put("relogioRecuado", i.relogioRecuado());
        i.motivo().ifPresent(m -> conteudo.put("motivo", m));
        i.provisorio().ifPresent(p -> conteudo.put("periodoProvisorio", p));
        i.licenca().ifPresent(l -> {
            conteudo.put("revisao", l.revisao());
            conteudo.put("validaAte", l.validaAte());
            conteudo.put("limites", l.limites());
        });
        conteudo.put("modulos", modulos.listar());
        return conteudo;
    }
}
