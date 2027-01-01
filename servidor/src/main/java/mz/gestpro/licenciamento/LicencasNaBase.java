package mz.gestpro.licenciamento;

import static mz.gestprobd.Tables.LICENCA_REVISAO;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import mz.gestpro.contratos.LicencasConhecidas;
import org.jooq.DSLContext;

/** Não precisa do Spring: a ferramenta de restauro corre com o servidor parado. */
public class LicencasNaBase implements LicencasConhecidas {
    @Override
    public Conhecida qual(DSLContext bd, String instalacao, byte[] ficheiro) {
        var l = LICENCA_REVISAO;
        var resumo = RevisaoAplicada.resumo(new String(ficheiro, StandardCharsets.UTF_8).strip());
        if (bd.fetchExists(l, l.INSTALACAO.eq(instalacao), l.SHA256.eq(resumo))) return Conhecida.DESTA_INSTALACAO;
        return bd.select(l.INSTALACAO).from(l).where(l.INSTALACAO.ne(instalacao)).orderBy(l.APLICADA_EM.desc(), l.REVISAO.desc()).limit(1).fetchOptional(l.INSTALACAO)
            .flatMap(anterior -> RevisaoAplicada.maior(bd, anterior))
            .filter(maior -> MessageDigest.isEqual(maior.sha256(), resumo)).map(m -> Conhecida.ANTERIOR).orElse(Conhecida.OUTRA);
    }
}
