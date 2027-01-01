#!/bin/bash
S=/private/tmp/claude-502/s/512890145197/scratchpad; source $S/pistas/servico.env; unset GESTPRO_DADOS GESTPRO_PORTO
export GESTPRO_POSTGRES_BIN=$S/pg18/pgsql/bin; cd $S/rev3/servidor; ./gradlew --console=plain -i test --tests '*RevTipoTest.soSe*'; echo "FIM $?"
