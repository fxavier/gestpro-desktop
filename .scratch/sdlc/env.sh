# source env.sh ; cada executor muda depois GESTPRO_BD_URL, porto e GESTPRO_DADOS para os seus
F=/Users/xavier/dev/code/workspace/2026/gestpro-desktop/.claude/worktrees
export JAVA_HOME=/Users/xavier/Library/Java/JavaVirtualMachines/openjdk-25.0.1/Contents/Home
export GESTPRO_BD_URL=${GESTPRO_BD_URL:-jdbc:postgresql://127.0.0.1:54318/gestpro} GESTPRO_BD_UTILIZADOR=gestpro GESTPRO_BD_PALAVRA_PASSE=gestpro
export GESTPRO_POSTGRES_BIN=$F/.ferramentas/pg18/pgsql/bin
PESADO=$F/planos/.scratch/sdlc/pesado.sh
