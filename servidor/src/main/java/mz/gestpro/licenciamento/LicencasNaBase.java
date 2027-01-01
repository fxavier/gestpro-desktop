package mz.gestpro.licenciamento;

import static mz.gestprobd.Tables.LICENCA_REVISAO;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import mz.gestpro.contratos.LicencasConhecidas;
import org.jooq.DSLContext;
import tools.jackson.databind.json.JsonMapper;

/** Não precisa do Spring: a ferramenta de restauro corre com o servidor parado. */
public class LicencasNaBase implements LicencasConhecidas {
    @Override
    public Conhecida qual(DSLContext bd, String instalacao, byte[] ficheiro) {
        var l = LICENCA_REVISAO;
        var texto = new String(ficheiro, StandardCharsets.UTF_8).strip();
        var resumo = RevisaoAplicada.resumo(texto);
        // Uma base de antes de uma renovação ainda não a conhece: vale o que o ficheiro diz de si.
        if (instalacao.equals(deQuem(texto))) return Conhecida.DESTA_INSTALACAO;
        return bd.select(l.INSTALACAO).from(l).where(l.INSTALACAO.ne(instalacao)).orderBy(l.APLICADA_EM.desc(), l.REVISAO.desc()).limit(1).fetchOptional(l.INSTALACAO)
            .flatMap(anterior -> RevisaoAplicada.maior(bd, anterior))
            .filter(maior -> MessageDigest.isEqual(maior.sha256(), resumo)).map(m -> Conhecida.ANTERIOR).orElse(Conhecida.OUTRA);
    }

    private static String deQuem(String jws) {
        try {
            return JsonMapper.shared().readTree(Base64.getUrlDecoder().decode(jws.split("\\.")[1])).path("instalacao").path("id").asString("");
        } catch (RuntimeException e) {
            return ""; // não é uma Licença: quem a recusa é o servidor
        }
    }
}
