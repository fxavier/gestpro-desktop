# Avisos

Está feito `GET /avisos` com as fontes das cópias, do licenciamento, do núcleo e da faturação. Faltam `ACTUALIZACAO_REPOSTA` e a fonte do arranque. `RENOVACAO_SEM_CONTACTO` só aparece quando houver serviço de renovação. A última secção está por fazer. Os limites da tabela são recomendação nossa. **[a provar]**: pressuposto que se prova antes de construir por cima.

Junta num só sítio o que precisa de atenção, com o que fazer.

Os tipos estão em `mz.gestpro.contratos`.

```java
/** O que um módulo tem a avisar agora. Calcula-se sempre, nunca se grava. */
public interface FonteDeAvisos { String nome(); List<Aviso> avisos(); }
/** `permissao` é a de quem o pode ver, e nula se é para todos. Não sai na resposta. */
public record Aviso(String codigo, Gravidade gravidade, Instant desde, Map<String, Object> dados, String permissao) { enum Gravidade { AVISO, FORTE, URGENTE } }
```

`GET /avisos`: CONSULTA, com sessão (também a aberta por PIN, porque o que pára a venda aparece ao caixa), `x-transaccao: propria`. Devolve-os por gravidade.

- Cada fonte tem a sua transacção e 2 s. Uma que falhe ou demore dá `AVISO_INDISPONIVEL`, de gravidade AVISO, com o nome dela em `dados.fonte`, e não derruba as outras. Também só aparece a quem tem `core_tenancy:configurar`.
- `desde` é nulo quando não se sabe; nunca se inventa.
- `dados` só leva números, datas e códigos, num só nível, com as chaves da segunda tabela e mais nenhuma. Uma chave nova é compatível; mudar o sentido de uma, ou tirá-la, não é. Nunca nomes, NUIT nem caminhos: isto vai também no diagnóstico.
- O texto e o «o que fazer» são do cliente, por código. Um código que o cliente não conheça mostra «Há um aviso que esta versão não conhece. Actualize este Posto.»
- **Quem vê:** os que pedem acção de administração só aparecem a quem tem `core_tenancy:configurar`, que só o ADMIN tem. `core_tenancy:ver` não serve: é de todos os papéis. O que pára a venda aparece a todos: `DISCO_CHEIO` urgente, `RELOGIO_RECUADO`, `SERIES_POR_CONFIRMAR` e `INSTALACAO_EM_LEITURA`, que já hoje é assim. Aos outros diz-se só que chamem o administrador. Filtra o servidor.
- O cliente pede ao entrar e, enquanto alguém o usa, de 15 em 15 minutos, e não a cada ecrã: um pedido sozinho renovava uma sessão abandonada.

| Código | Gravidade e quando (a ajustar no piloto) | O que fazer | Fonte |
| --- | --- | --- | --- |
| `COPIA_ATRASADA` | FORTE: `atrasada` de `consultarCopias`, com a mesma função | Ligar o disco das cópias; «Copiar agora» | cópias |
| `COPIAS_POR_CONFIGURAR` | FORTE: `SEM_DESTINO`, `SEM_CODIGO` ou `SEM_ESCOLHA` | Pedir apoio para indicar o destino | cópias |
| `RESTAURO_POR_TESTAR` | AVISO: último teste com mais de 14 dias (a Vigia testa de 7 em 7); FORTE: o último falhou | Repetir; se falhar outra vez, trocar o disco | cópias |
| `DISCO_CHEIO` | AVISO abaixo de 2 GB; URGENTE abaixo de 500 MB. A emissão pára aos 200 MB (`RegistoDeSeries`) | Libertar espaço no disco do Servidor | núcleo |
| `RELOGIO_RECUADO` | URGENTE | Acertar o relógio do Servidor | licenciamento |
| `LICENCA_A_ACABAR`, `LICENCA_EM_TOLERANCIA`, `INSTALACAO_EM_LEITURA`, `PERIODO_PROVISORIO` | como hoje em `Avisos.tsx`: 30, 15 e 7 dias | Pedir a renovação | licenciamento |
| `LIMITE_EXCEDIDO` | FORTE: `excedida`, com o que se passou: utilizadores, Postos ou armazéns | Desactivar o que está a mais ou pedir mais | licenciamento |
| `RENOVACAO_SEM_CONTACTO` | AVISO: `ligada` e `disponivel`, sem contacto há 14 dias (contados da mais recente de `contacto_em` e `mudada_em`: quem acabou de a ligar não está em falta) e a 30 dias ou menos do fim | Ligar à internet, ou pedir o ficheiro | licenciamento |
| `TAXAS_ANTIGAS` | AVISO: pacote com mais de 180 dias. Obriga-nos a emitir um pelo menos de seis em seis meses, mesmo sem mudanças; senão o aviso não desaparece | Importar o pacote de taxas | núcleo |
| `SERIES_POR_CONFIRMAR` | URGENTE | Abrir a decisão das séries | núcleo |
| `INTEGRIDADE_FALHADA` | URGENTE: a última verificação deu erro | Não apagar nada; enviar o diagnóstico | faturação |
| `ACTUALIZACAO_REPOSTA` | FORTE durante 7 dias, depois AVISO: marca em `REPOSTA`. Desaparece com uma actualização que chegue a `ACEITE` | Continua a vender; enviar o diagnóstico | arranque |
| `MES_POR_FECHAR` | AVISO: depois do dia 10, um mês anterior com movimento por fechar. Só para quem pode fechar | Abrir o mês e ver os impedimentos | núcleo |

`AVISO_INDISPONIVEL` não está na tabela porque não é de nenhuma fonte: «Não foi possível verificar uma parte do sistema. Se continuar, envie o diagnóstico.»

### O que vai em `dados`

Um instante é ISO 8601 em UTC; `mes` é `AAAA-MM`; os dias são os de `diasRestantes` de `Licenca`, arredondados para cima. «?» quer dizer que pode faltar.

| Código | Chaves |
| --- | --- |
| `AVISO_INDISPONIVEL` | `fonte`: `COPIAS`, `LICENCIAMENTO`, `NUCLEO`, `FATURACAO` ou `ARRANQUE`. Texto aberto, como o código |
| `COPIA_ATRASADA` | `ultimaEm?`: a última que correu bem; falta se nunca houve. `erro?`: um `ErroDeCopia`, se a última tentativa falhou |
| `COPIAS_POR_CONFIGURAR` | `falta`: `SEM_DESTINO`, `SEM_CODIGO` ou `SEM_ESCOLHA` |
| `RESTAURO_POR_TESTAR` | `ultimoEm?`: o último teste, tenha corrido bem ou não; falta se nunca houve. `erro?`: um `ErroDeCopia`, só quando é FORTE |
| `DISCO_CHEIO` | `livres`: octetos livres no disco da pasta de dados |
| `RELOGIO_RECUADO` | nenhuma |
| `LICENCA_A_ACABAR`, `LICENCA_EM_TOLERANCIA` | `dias`: até `validaAte`, ou até ao fim da Tolerância. `validaAte` |
| `PERIODO_PROVISORIO` | `dias`, `ate` |
| `INSTALACAO_EM_LEITURA` | `motivo`: `SEM_FICHEIRO`, `FICHEIRO_RECUSADO`, `LICENCA_TERMINADA`, `PROVISORIO_TERMINADO` ou `PROVISORIO_PARADO` (o relógio está fora do período) |
| `LIMITE_EXCEDIDO` | `limite`: `UTILIZADORES`, `POSTOS` ou `ARMAZENS`. `tem`, `permite`. Um aviso por limite excedido |
| `RENOVACAO_SEM_CONTACTO` | `dias`: até `validaAte`. `contactoEm?`: falta se o serviço nunca respondeu |
| `TAXAS_ANTIGAS` | `dias`: a idade do pacote |
| `SERIES_POR_CONFIRMAR` | `motivo`: o de `consultarRegistoDeSeries` |
| `INTEGRIDADE_FALHADA` | `falhas`: quantos documentos. `verificadaEm` |
| `ACTUALIZACAO_REPOSTA` | `de`, `para`: a versão que está a trabalhar e a que falhou |
| `MES_POR_FECHAR` | `mes`: o mais antigo por fechar. `quantos` |

Os avisos que `Avisos.tsx` já calcula passam para aqui **no mesmo commit** em que saem de lá, para nunca aparecerem a dobrar.

**Cada aviso tem um teste que o provoca por código de produção e outro que o faz desaparecer.** E há um para quem vê: com todos provocados ao mesmo tempo, e uma fonte a falhar, um OPERADOR entrado por PIN recebe só os que param a venda, e nenhum de administração.

## Quando o Servidor não responde

A base que não arranca também não deixa arrancar o servidor, e nenhuma API o pode dizer. Com `SERVIDOR_INACESSIVEL`, a janela mostra passos por ordem: cabo e rede; o computador do Servidor está ligado?; reiniciá-lo uma vez; pedir apoio. Nunca manda apagar nem reinstalar.

No computador do Servidor, `gestpro-instalacao diagnostico` (administrador) faz um zip com o servidor parado:

- estado dos dois serviços, versões do programa e do pacote, `versao.txt`, marca de actualização, espaço livre, tamanho das pastas;
- os últimos registos do servidor, de um ficheiro **à parte, que o servidor escreve já filtrado** pela regra dos `RegistosRecentes` (hora, nível, classe e mensagem sem argumentos), com tamanho limitado. Liga-se na configuração do logback e não num componente do Spring: o que mais interessa aqui é o que falha antes de haver Spring, como uma migração ou a base. Os registos normais não servem: são texto já composto, com os argumentos dentro, e não se conseguem limpar depois;
- dos registos do PostgreSQL, **só hora, gravidade e SQLSTATE**, nunca o texto: `DETAIL` pode trazer valores das linhas. Linha que não se reconheça não entra;
- nunca `servidor.properties`, palavras-passe, chaves, Licença nem nomes de ficheiros de documentos.

`DiagnosticoTest` alarga-se: semeia nome, NUIT e valores únicos e procura-os em todo o zip, também dentro dos registos. Na configuração da base mantém-se `log_error_verbosity = terse` e junta-se `%e` (SQLSTATE) a `log_line_prefix`; quem faz o zip lê só o prefixo de cada linha e a gravidade a seguir, de uma lista fixa. As bases já instaladas têm o seu `postgresql.conf`, que só se escreve ao criá-las: a actualização tem de o mudar. **[a provar]** com uma violação de chave única que traga um nome.
