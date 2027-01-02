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
import java.util.UUID;
import java.util.function.Function;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.DireitoAosModulos;
import mz.gestpro.contratos.Ficheiros;
import mz.gestpro.contratos.IdentidadeDaInstalacao;
import mz.gestpro.contratos.Recusa;
import mz.gestpro.contratos.TipoDaLicenca;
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
public class LicencaDaInstalacao implements DireitoAosModulos, TitularDaInstalacao, TipoDaLicenca {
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
    private final PeriodoProvisorio provisorio;

    LicencaDaInstalacao(VerificadorDeFicheiros verificador, RelogioDaInstalacao relogio, IdentidadeDaInstalacao instalacao,
            Ficheiros ficheiros, DSLContext bd, Clock clock, PlatformTransactionManager transaccoes, PeriodoProvisorio provisorio) {
        this.verificador = verificador;
        this.relogio = relogio;
        this.instalacao = instalacao;
        this.ficheiros = ficheiros;
        this.bd = bd;
        this.clock = clock;
        this.transaccao = new TransactionTemplate(transaccoes);
        this.provisorio = provisorio;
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
        var situacao = licenca == null ? Situacao.LEITURA : licenca.situacao(agora);
        if (licenca == null) {
            var anterior = provisorio.anterior().filter(a -> a.aDecorrer(agora));
            if (anterior.isPresent()) {
                licenca = anterior.get().licenca();
                situacao = Situacao.PROVISORIA;
            }
        }
        var postos = licenca == null ? OptionalInt.of(1) : limite(licenca.limites().postos());
        if (situacao == Situacao.LEITURA)
            return new Direito(Situacao.LEITURA, Set.of(), OptionalInt.empty(), OptionalInt.empty(), postos);
        return new Direito(situacao, licenca.modulos(), limite(licenca.limites().utilizadores()), limite(licenca.limites().armazens()), postos);
    }

    @Override
    public Optional<Titular> titular() {
        // A de antes continua a dizer de quem são os documentos, também antes e depois do Período provisório.
        return Optional.ofNullable(guardada().licenca()).or(() -> provisorio.anterior().map(PeriodoProvisorio.Anterior::licenca)).map(l -> new Titular(l.cliente(), l.nuit()));
    }

    /** Só lê: pergunta-se já com séries trancadas, e registar aqui uma Revisão tomava a tranca da Licença fora da ordem. */
    @Override
    public Optional<Tipo> tipo() {
        return Optional.ofNullable(guardada(l -> maiorRevisao().flatMap(m -> m.recusa(l))).licenca())
            .or(() -> provisorio.anterior().map(PeriodoProvisorio.Anterior::licenca)).map(Licenca::tipo);
    }

    public InformacaoDaLicenca consultar() {
        var guardada = guardada();
        var agora = relogio.ver(clock.instant());
        return guardada.licenca() != null ? informacao(guardada.licenca(), agora) : semLicencaPropria(guardada.motivo(), agora);
    }

    /** Na mesma transacção da auditoria. Devolve a situação que passa a valer. */
    @Transactional
    public InformacaoDaLicenca iniciarPeriodoProvisorio(UUID autor) {
        provisorio.iniciar(autor);
        return consultar();
    }

    private InformacaoDaLicenca semLicencaPropria(Motivo motivo, Instant agora) {
        var anterior = provisorio.anterior();
        var periodo = anterior.flatMap(a -> a.informacao(agora));
        if (anterior.isEmpty() || !anterior.get().aDecorrer(agora))
            return new InformacaoDaLicenca(Situacao.LEITURA, relogio.recuado(), Optional.of(motivo), Optional.empty(), OptionalInt.empty(), periodo);
        return new InformacaoDaLicenca(Situacao.PROVISORIA, relogio.recuado(), Optional.empty(), Optional.of(dados(anterior.get().licenca())),
            OptionalInt.of(diasAte(anterior.get().ate(agora), agora)), periodo);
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
        return guardada(this::conferir);
    }

    private Guardada guardada(Function<Licenca, Optional<CodigoErro>> conferir) {
        try {
            while (true) {
                var conteudo = ficheiros.ler(FICHEIRO);
                if (conteudo.isEmpty()) return new Guardada(null, Motivo.SEM_FICHEIRO);
                CodigoErro codigo;
                try {
                    var licenca = verificar(conteudo.get());
                    var recusa = conferir.apply(licenca);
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
        RevisaoAplicada.trancar(bd);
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
        return RevisaoAplicada.maior(bd, instalacao.id());
    }

    private InformacaoDaLicenca informacao(Licenca l, Instant agora) {
        var situacao = l.situacao(agora);
        var dias = switch (situacao) {
            case VALIDA -> OptionalInt.of(diasAte(l.validaAte(), agora));
            case TOLERANCIA -> OptionalInt.of(diasAte(l.toleranciaAte(), agora));
            case LEITURA, PROVISORIA -> OptionalInt.empty();
        };
        return new InformacaoDaLicenca(situacao, relogio.recuado(), Optional.empty(), Optional.of(dados(l)), dias, Optional.empty());
    }

    private static Dados dados(Licenca l) {
        return new Dados(l.revisao(), l.cliente(), l.validaAte(), l.toleranciaAte(), l.limites());
    }

    private static int diasAte(Instant fim, Instant agora) {
        return Math.toIntExact(Duration.between(agora, fim).plusDays(1).minusNanos(1).toDays());
    }

    private static OptionalInt limite(Integer valor) {
        return valor == null ? OptionalInt.empty() : OptionalInt.of(valor);
    }
}
