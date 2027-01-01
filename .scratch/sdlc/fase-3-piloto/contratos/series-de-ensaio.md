# Séries de ensaio (rascunho)

Destino: `docs/contratos/servidor.md`, junto das séries. Decisão 4.1 da fase 3, aceite pelo utilizador: o piloto usa séries `ENS-`.

- Uma base de ensaio (Licença `DEMONSTRACAO`) abre **todos** os tipos com `ENS-` antes do prefixo: `ENS-FAT/2027/000001`, `ENS-PC/2027/000001`. A marca é da base e vale também para os tipos que uma versão posterior traga.
- **Onde se guarda:** tabela `natureza (unica boolean PRIMARY KEY DEFAULT true CHECK (unica), ensaio boolean NOT NULL)`, só de acréscimos, como `origem`. Dono: `nucleo.series`. Escreve-a quem abre a primeira série da base, seja a primeira emissão ou `ENCERRAR`, pelo tipo da Licença em vigor. A migração grava `false` nas bases que já têm alguma série.
- **Depois de fixada**, emitir ou encerrar com uma Licença da outra natureza recusa-se com `NATUREZA_DIFERENTE` (409). Consultar, exportar e importar a Licença continuam.
- Depois de `ENCERRAR`, o sufixo fica no fim: `ENS-FAT-XXXX/2027`. `criarSeFaltar` herda só os quatro caracteres do sufixo; `ENS-` vem da base, nunca de outra série.
- **Registo externo:** hoje só aceita `([A-Z]+)(-[A-Z0-9]{4})?/ano`, e uma série `ENS-FAT/2027` deixava o ficheiro inválido, como se faltasse. Passa a `(?:ENS-)?([A-Z]+)(-[A-Z0-9]{4})?/([0-9]{4})`: o grupo 1 continua a ser só o tipo, porque `Nome.de` o compara com `Tipo.prefixo()`. `ENS` não pode ser prefixo de nenhum tipo.
- **Outros sítios que conhecem a forma dos números**, a mudar no mesmo commit: o CHECK `contingencia` de `fatura` (V20, com migração nova) e `Contingencia.java`, que passam a recusar também `ENS-FAT…` e `ENS-FR…` num papel; e a expressão de `Integridade.java` que procura o número no histórico. Confirmar que PDF, talões e CSV do mês aguentam o número mais comprido.
- Um programa anterior não lê um registo com `ENS-`. Não se repõe uma cópia de ensaio com uma versão anterior a esta.
- A mudança do Registo externo entra **antes** de se poder abrir a primeira série `ENS-`.

Provas: gravar e reler o registo com `ENS-FAT/2027` e `ENS-FAT-XXXX/2027`; repor uma cópia de ensaio com `CONTINUAR` e com `ENCERRAR`, sem repetir números; um papel com o número `ENS-FAT/2027/000002` recusa-se; `ENCERRAR` antes da primeira emissão numa base de ensaio; emitir com a Licença da outra natureza; um tipo novo numa base de ensaio que já encerrou nasce com `ENS-` e com o sufixo.
