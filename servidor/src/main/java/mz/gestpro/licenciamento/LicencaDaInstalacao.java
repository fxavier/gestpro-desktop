package mz.gestpro.licenciamento;

import static mz.gestprobd.Tables.LICENCA_REVISAO;

import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.DireitoAosModulos;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.TitularDaInstalacao;
import mz.gestpro.licenciamento.InformacaoDaLicenca.Dados;
import mz.gestpro.licenciamento.InformacaoDaLicenca.Motivo;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A Licença em vigor. Cada consulta lê o ficheiro guardado e compara-o com a maior Revisão da base. Só a assinatura e
 * a forma (regras 1 a 7) ficam em memória, porque dependem apenas dos octetos do ficheiro e da Instalação.
 */
@Service
public class LicencaDaInstalacao implements DireitoAosModulos, TitularDaInstalacao {
    static final String FICHEIRO = "licenca/licenca.lic";
    private static final Logger REGISTO = LoggerFactory.getLogger(LicencaDaInstalacao.class);

    /** Ou há licença ou há motivo. */
    private record Guardada(Licenca licenca, Motivo motivo) {}

    private record Verificada(byte[] conteudo, String instalacao, Licenca licenca) {}

    private volatile Verificada ultimaVerificada;
    private volatile String ultimaRecusa;
    private final VerificadorDeFicheiros verificador;
    private final RelogioDaInstalacao relogio;
    private final IdentidadeDaInstalacao instalacao;
    private final Ficheiros ficheiros;
    private final DSLContext bd;
    private final Clock clock;
    private final TransactionTemplate transaccao;

    LicencaDaInstalacao(VerificadorDeFicheiros verificador, RelogioDaInstalacao relogio, IdentidadeDaInstalacao instalacao,
            Ficheiros ficheiros, DSLContext bd, Clock clock, PlatformTransactionManager transaccoes) {
        this.verificador = verificador;
        this.relogio = relogio;
        this.instalacao = instalacao;
        this.ficheiros = ficheiros;
        this.bd = bd;
        this.clock = clock;
        this.transaccao = new TransactionTemplate(transaccoes);
    }

    @EventListener(ApplicationReadyEvent.class)
    void aoArrancar() {
        var info = consultar();
        REGISTO.info("Licença: {}{}", info.situacao(), info.motivo().map(m -> " (" + m + ")").orElse(""));
    }

    @Override
    public Direito actual() {
        var licenca = guardada().licenca();
        var agora = relogio.ver(clock.instant());
        var postos = licenca == null ? OptionalInt.of(1) : limite(licenca.limites().postos());
        if (licenca == null || licenca.situacao(agora) == Situacao.LEITURA)
            return new Direito(Situacao.LEITURA, Set.of(), OptionalInt.empty(), OptionalInt.empty(), postos);
        return new Direito(licenca.situacao(agora), licenca.modulos(), limite(licenca.limites().utilizadores()), limite(licenca.limites().armazens()), postos);
    }

    @Override
    public Optional<Titular> titular() {
        return Optional.ofNullable(guardada().licenca()).map(l -> new Titular(l.cliente(), l.nuit()));
    }

    public InformacaoDaLicenca consultar() {
        var guardada = guardada();
        var agora = relogio.ver(clock.instant());
        return guardada.licenca() != null ? informacao(guardada.licenca(), agora)
            : new InformacaoDaLicenca(Situacao.LEITURA, relogio.recuado(), Optional.of(guardada.motivo()), Optional.empty(), OptionalInt.empty());
    }

    /** Recusa com o código da primeira regra do contrato que falhar. Importar outra vez a mesma repõe o ficheiro. */
    @Transactional
    public InformacaoDaLicenca importar(String ficheiro) {
        var licenca = verificador.licenca(ficheiro);
        aplicar(licenca).ifPresent(codigo -> { throw new Recusa(codigo); });
        // Dentro da transacção e com a tranca ainda presa: a última Revisão a gravar o ficheiro é a maior.
        ficheiros.gravar(FICHEIRO, licenca.jws().getBytes(StandardCharsets.US_ASCII));
        return informacao(licenca, relogio.ver(clock.instant()));
    }

    private Guardada guardada() {
        try {
            while (true) {
                var conteudo = ficheiros.ler(FICHEIRO);
                if (conteudo.isEmpty()) return new Guardada(null, Motivo.SEM_FICHEIRO);
                CodigoErro codigo;
                try {
                    var licenca = verificar(conteudo.get());
                    var recusa = conferir(licenca);
                    if (recusa.isEmpty()) {
                        ultimaRecusa = null;
                        return new Guardada(licenca, null);
                    }
                    codigo = recusa.get();
                } catch (Recusa e) {
                    codigo = e.codigo();
                }
                // Uma importação pode ter trocado o ficheiro entre a leitura e a comparação com a base.
                if (Arrays.equals(conteudo.get(), ficheiros.ler(FICHEIRO).orElse(null))) return recusada(codigo.name());
            }
        } catch (UncheckedIOException e) {
            // Não impede a consulta dos documentos: vale como recusado.
            return recusada("não se consegue ler (" + e.getCause() + ")");
        }
    }

    /** Corre a cada pedido: só vai aos registos quando a causa muda. */
    private Guardada recusada(String causa) {
        if (!causa.equals(ultimaRecusa)) REGISTO.warn("Licença guardada recusada: {}", causa);
        ultimaRecusa = causa;
        return new Guardada(null, Motivo.FICHEIRO_RECUSADO);
    }

    private Licenca verificar(byte[] conteudo) {
        var ultima = ultimaVerificada;
        var id = instalacao.id();
        if (ultima != null && ultima.instalacao().equals(id) && Arrays.equals(ultima.conteudo(), conteudo)) return ultima.licenca();
        var licenca = verificador.licenca(new String(conteudo, StandardCharsets.UTF_8));
        ultimaVerificada = new Verificada(conteudo, id, licenca);
        return licenca;
    }

    /** Regras 8 e 9 sobre o ficheiro guardado. Uma Revisão que falta na base (COMMIT falhado, base reposta) é acrescentada. */
    private Optional<CodigoErro> conferir(Licenca licenca) {
        var maior = maiorRevisao();
        if (maior.isPresent() && licenca.revisao() <= maior.get().revisao()) return maior.get().recusa(licenca);
        return transaccao.execute(t -> aplicar(licenca));
    }

    /** Só dentro de uma transacção. Devolve a recusa em vez de a lançar, para não estragar a transacção de quem só consulta. */
    private Optional<CodigoErro> aplicar(Licenca licenca) {
        bd.execute("SELECT pg_advisory_xact_lock(hashtext('licenciamento:licenca'))");
        var recusa = maiorRevisao().flatMap(m -> m.recusa(licenca));
        if (recusa.isPresent()) return recusa;
        int novas = bd.insertInto(LICENCA_REVISAO)
            .set(LICENCA_REVISAO.INSTALACAO, instalacao.id())
            .set(LICENCA_REVISAO.REVISAO, licenca.revisao())
            .set(LICENCA_REVISAO.LICENCA_ID, licenca.id())
            .set(LICENCA_REVISAO.SHA256, RevisaoAplicada.resumo(licenca.jws()))
            .set(LICENCA_REVISAO.APLICADA_EM, clock.instant())
            .onConflictDoNothing().execute();
        // Só na primeira vez: repetir desfaria um desbloqueio aplicado depois.
        if (novas == 1) relogio.contar(licenca.emitidaEm());
        return Optional.empty();
    }

    private Optional<RevisaoAplicada> maiorRevisao() {
        return bd.select(LICENCA_REVISAO.REVISAO, LICENCA_REVISAO.SHA256).from(LICENCA_REVISAO)
            .where(LICENCA_REVISAO.INSTALACAO.eq(instalacao.id()))
            .orderBy(LICENCA_REVISAO.REVISAO.desc()).limit(1)
            .fetchOptional(r -> new RevisaoAplicada(r.value1(), r.value2()));
    }

    private InformacaoDaLicenca informacao(Licenca l, Instant agora) {
        var situacao = l.situacao(agora);
        var dados = new Dados(l.revisao(), l.cliente(), l.validaAte(), l.toleranciaAte(), l.limites());
        var dias = switch (situacao) {
            case VALIDA -> OptionalInt.of(diasAte(l.validaAte(), agora));
            case TOLERANCIA -> OptionalInt.of(diasAte(l.toleranciaAte(), agora));
            case LEITURA -> OptionalInt.empty();
        };
        return new InformacaoDaLicenca(situacao, relogio.recuado(), Optional.empty(), Optional.of(dados), dias);
    }

    private static int diasAte(Instant fim, Instant agora) {
        return Math.toIntExact(Duration.between(agora, fim).plusDays(1).minusNanos(1).toDays());
    }

    private static OptionalInt limite(Integer valor) {
        return valor == null ? OptionalInt.empty() : OptionalInt.of(valor);
    }
}
