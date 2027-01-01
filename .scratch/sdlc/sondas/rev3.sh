#!/bin/bash
S=/private/tmp/claude-502/s/512890145197/scratchpad; source $S/pistas/servico.env; unset GESTPRO_DADOS GESTPRO_PORTO
export GESTPRO_POSTGRES_BIN=$S/pg18/pgsql/bin; G="./gradlew --console=plain"
cd $S/rev3v/servidor && $G bootJar -q; echo "JARV $?"
cd $S/rev3/servidor && $G bootJar -q; echo "JAR $?"
$G -i test --tests '*RevTipoTest' --tests '*OrigemTest' --tests '*CopiaDeOutroTipoTest' --tests '*VerificacoesTest' --tests '*PacoteDeTesteTest' --tests '*PacoteTest' --tests '*ChavesDeLicencaTest' --tests '*OperacoesDeContabilidadeTest' --tests '*MigracaoDoRegistoTest' --tests '*DonosDasTabelasTest' ; echo "BASE exit=$?"
mut() { n=$1; shift; python3 -c "$1" || echo "NAO APLICOU $n"; shift; $G test "$@"; echo "MUT-$n exit=$?"; git checkout -q -- src/main; }
T='import sys
def t(f,a,c):
    f="src/main/"+f; s=open(f).read(); assert a in s; open(f,"w").write(s.replace(a,c,1))
'
mut 1-agenda-e-cruzadas "$T
t('java/mz/gestpro/faturacao/Verificacoes.java','relogio.scheduleWithFixedDelay(this::verSeEAltura, cada.toMillis() / 3, cada.toMillis(), TimeUnit.MILLISECONDS);','TimeUnit.DAYS.name();')
t('java/mz/gestpro/faturacao/Verificacoes.java','numero < guardada || ','')
t('java/mz/gestpro/licenciamento/ConfiguracaoDoLicenciamento.java','embebidas(pacote.deTeste())','embebidas(false)')
t('java/mz/gestpro/nucleo/contabilidade/OperacoesDeContabilidade.java','LANCAMENTO.DATA, LANCAMENTO.NUMERO, LANCAMENTO.ID, PARTIDA.ORDEM)','LANCAMENTO.DATA)')
" --tests '*VerificacoesTest' --tests '*ChavesDeLicencaTest' --tests '*OperacoesDeContabilidadeTest'
mut 2-isRunning-ordem "$T
t('java/mz/gestpro/faturacao/Verificacoes.java',' || !isRunning()','')
t('java/mz/gestpro/nucleo/contabilidade/OperacoesDeContabilidade.java','LANCAMENTO.ID, PARTIDA.ORDEM)','LANCAMENTO.ID)')
t('resources/db/migration/V23__origem.sql','SELECT false WHERE EXISTS (SELECT FROM utilizador)','SELECT false WHERE false')
" --tests '*VerificacoesTest' --tests '*OperacoesDeContabilidadeTest' --tests '*OrigemTest'
