package mz.gestpro.identidade;

import static mz.gestprobd.Tables.CODIGO_EMPARELHAMENTO;
import static mz.gestprobd.Tables.CODIGO_RECUPERACAO;
import static mz.gestprobd.Tables.FALHA_ENTRADA;
import static mz.gestprobd.Tables.PAPEL;
import static mz.gestprobd.Tables.PAPEL_PERMISSAO;
import static mz.gestprobd.Tables.PERMISSAO;
import static mz.gestprobd.Tables.PIN;
import static mz.gestprobd.Tables.POSTO;
import static mz.gestprobd.Tables.REGISTO_ACESSO;
import static mz.gestprobd.Tables.SESSAO;
import static mz.gestprobd.Tables.UTILIZADOR;
import static mz.gestprobd.Tables.UTILIZADOR_PAPEL;

import java.util.List;
import java.util.Map;
import mz.gestpro.contratos.DadosExportaveis;
import org.jooq.Table;
import org.springframework.stereotype.Component;

@Component
class DadosDaIdentidade implements DadosExportaveis {
    @Override
    public List<Ficheiro> ficheiros() {
        return List.of(
            new Ficheiro("utilizadores", UTILIZADOR, "Utilizadores").sem(Map.of(UTILIZADOR.PALAVRA_PASSE, "é um segredo")),
            new Ficheiro("utilizadores-papeis", UTILIZADOR_PAPEL, "Papéis de cada utilizador"),
            new Ficheiro("postos", POSTO, "Postos emparelhados, e os que já não servem").sem(Map.of(POSTO.SEGREDO_SHA256, "é um segredo")),
            new Ficheiro("acessos", REGISTO_ACESSO, "Entradas, saídas e mudanças de palavra-passe, de PIN e de códigos"));
    }

    @Override
    public Map<Table<?>, String> deFora() {
        return Map.of(
            SESSAO, "quem está a usar o GestPro neste momento, com os segredos das sessões",
            PIN, "os PIN",
            CODIGO_RECUPERACAO, "o Código de recuperação",
            CODIGO_EMPARELHAMENTO, "os códigos para juntar um Posto, que valem por minutos",
            FALHA_ENTRADA, "as tentativas de entrada falhadas ainda por esquecer",
            PAPEL, "a lista de papéis, que é igual em todas as Instalações",
            PERMISSAO, "a lista de permissões, que é igual em todas as Instalações",
            PAPEL_PERMISSAO, "o que cada papel pode fazer, que é igual em todas as Instalações");
    }
}
