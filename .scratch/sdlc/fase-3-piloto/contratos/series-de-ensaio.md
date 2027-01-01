# Séries de ensaio (rascunho)

Destino: `docs/contratos/servidor.md`, junto das séries. Decisão 4.1 da fase 3, aceite pelo utilizador: o piloto usa séries `ENS-`.

- Uma base de ensaio (Licença `DEMONSTRACAO`) abre **todos** os tipos com `ENS-` antes do prefixo: `ENS-FAT/2027/000001`, `ENS-PC/2027/000001`. A marca é da base, fixada na primeira emissão, e vale também para os tipos que uma versão posterior traga.
- Depois de `ENCERRAR`, o sufixo fica no fim: `ENS-FAT-XXXX/2027`. `criarSeFaltar` herda só os quatro caracteres do sufixo; `ENS-` vem da base, nunca de outra série.
- **Registo externo:** hoje só aceita `([A-Z]+)(-[A-Z0-9]{4})?/ano`, e uma série `ENS-FAT/2027` deixava o ficheiro inválido, como se faltasse. Passa a `((?:ENS-)?[A-Z]+)(-[A-Z0-9]{4})?/ano`. `ENS` não pode ser prefixo de nenhum tipo.
- Um programa anterior não lê um registo com `ENS-`. Não se repõe uma cópia de ensaio com uma versão anterior a esta.
- A mudança do Registo externo entra **antes** de se poder abrir a primeira série `ENS-`.

Provas: gravar e reler o registo com `ENS-FAT/2027` e `ENS-FAT-XXXX/2027`; repor uma cópia de ensaio com `CONTINUAR` e com `ENCERRAR`, sem repetir números; um tipo novo numa base de ensaio que já encerrou nasce com `ENS-` e com o sufixo.
