# Carga, 72 h e cortes

Enche um servidor GestPro verdadeiro por HTTPS, põe-no sob carga e confere que nada se perdeu. Só precisa de Node 24 (sem `npm install`). Nunca escreve na base.

Os testes, sem servidor verdadeiro: `node --test carga/*.test.mjs`.

## Preparar a máquina Windows

Os passos no Windows ainda não foram experimentados: a ferramenta só correu em macOS.

Na máquina do Servidor (dedicada: os dados são de ensaio e não têm valor fiscal). `preparar --jar` **recusa um pacote normal**, sem lhe tocar:

1. Instalar um **pacote de teste** (`docs/contratos/instalacao.md`, «Pacotes de teste»). O pacote pede uma chave pública qualquer; a privada não é precisa, porque a ferramenta troca-a:

   ```
   node -e "console.log(JSON.stringify({'teste-1':require('crypto').generateKeyPairSync('ed25519').publicKey.export({type:'spki',format:'der'}).toString('base64')}))"
   ```

2. Ter este repositório e um **JDK 25** em `JAVA_HOME` (o Java do pacote não traz o `jar`).
3. Na Linha de comandos (`cmd`) **de administrador**, parar o serviço e correr `preparar`:

   ```
   sc.exe stop GestProServidor
   node carga\carga.mjs preparar --pasta C:\carga --dados C:\ProgramData\GestPro\dados --jar "C:\Program Files\GestPro Servidor\servico\servidor.jar"
   ```

   Quando disser que está à espera, noutra janela: `sc.exe start GestProServidor`.

`preparar` gera uma chave de licença que só existe enquanto corre, põe a pública no `.jar`, cria o administrador, importa a licença e cria 8 Postos, cada um com operador, terminal e caixa. Correr outra vez com `--jar` (com o serviço parado) emite a Revisão seguinte. Actualizar ou reinstalar o Servidor desfaz a marca.

Com uma licença verdadeira para a Instalação, use `--licenca ficheiro.lic` em vez de `--jar`.

A `--pasta` fica com as palavras-passe dos utilizadores de ensaio e os diários. Não a apague entre comandos. **Quando guardar uma cópia da base, guarde a `--pasta` do mesmo momento**, com a carga parada; quem repõe uma repõe as duas. Diários mais novos do que a base dão `DADOS ERRADOS`.

Os diários vão para o disco antes de cada pedido. Em Linux e macOS a pasta também, quando o ficheiro se cria; **o Windows não o permite**, e aí fica por conta do sistema de ficheiros que um diário acabado de criar sobreviva a um corte. Faça o primeiro corte só com a carga a correr há mais de um minuto.

**Correr a carga de outro computador** (aconselhado para os cortes): copie a `--pasta` e junte `--endereco https://<servidor>:8443` ao primeiro comando.

## Os comandos

```
node carga\carga.mjs volume   --pasta C:\carga                      # 300 000 vendas, 5 000 produtos, 2 000 clientes
node carga\carga.mjs carga    --pasta C:\carga --duracao 72h        # 5 Postos, 300 vendas/h; pico de 8 e 1200/h por 15 min, em cada 24 h
node carga\carga.mjs conferir --pasta C:\carga
```

`volume` e `carga` podem ser interrompidos e voltar a correr: o que ficou sem resposta repete-se com o mesmo `id`, e o `volume` continua onde ia. `--dados <pasta>` mostra o disco (só no próprio servidor).

Opções: `--vendas`, `--produtos`, `--clientes`, `--postos`, `--ritmo` (vendas/h), `--duracao` (`90s`, `5m`, `72h`), `--pico-postos`, `--pico-ritmo`, `--pico-min`, `--pico-aos` (minutos), `--pico-cada-h`, `--devolucoes` (por cada 100 vendas; 4), `--semente`, `--com-cortes`, `--sem-conferir`, `--amostra`.

### Quanto tempo leva o volume

O `volume` diz o ritmo e o tempo de 30 em 30 segundos. Num Mac Intel, com poucas centenas de vendas, viram-se cerca de 10 vendas/s, ou seja **8 h** para 300 000; o registo de séries (~43 ms por emissão) não deixa passar muito das 20/s (4 h). Meça na máquina, deixe correr de noite e, **no fim, faça uma Cópia de segurança e guarde-a**: repõe-se em minutos, em vez de voltar a encher. As vendas ficam todas com a data de hoje, no mesmo mês.

Com 300 000 vendas os diários ocupam uns 250 MB, e o `conferir` lê o servidor 50 a 50 (o tempo disso não foi medido a esta escala). Antes, no `cmd`: `set NODE_OPTIONS=--max-old-space-size=8192`.

## Metas e resultados

| Meta | Quem a mede |
| --- | --- |
| Confirmar uma venda: p95 ≤ 1 s, p99 ≤ 2 s | a ferramenta: o que o Posto esperou, do primeiro envio à confirmação, com as repetições (o tempo de cada tentativa vai à parte). Com `--com-cortes`, não contam as vendas que caiam numa **janela de corte observada** (ver «Os 20 cortes a frio») |
| Ritmo: pelo menos 90% das vendas pedidas, sem recusas, respostas 5xx nem pedidos sem resposta | a ferramenta (`--com-cortes` dispensa o ritmo, as faltas de resposta e os 503). `REGISTO_DE_SERIES_INDISPONIVEL` falha sempre |
| «Com cópia a correr» | à mão: configurar as cópias na janela e carregar em «Copiar agora» durante o pico |
| 72 h sem falhas de numeração, integridade certa | `conferir` |
| Memória e ligações sem subida contínua | à mão (abaixo) |
| Fechar o mês ≤ 60 s | não coberto: o fecho ainda não existe |

Saída do comando:

| Saída | Quer dizer |
| --- | --- |
| 0 | dados certos e metas cumpridas |
| 1 | **META FALHADA**: lento, abaixo do ritmo ou com recusas; os dados estão certos |
| 2 | **DADOS ERRADOS**: perdeu-se, duplicou-se ou não bate. É defeito: guarde a `--pasta`, os registos do servidor e a base |
| 3 | não se conseguiu correr (a ferramenta, a preparação ou o servidor) |

`conferir` primeiro só lê, e compara tudo o que foi confirmado; se faltar alguma coisa, para aí, sem repetir pedidos (repetir recriava-a). Só depois repete o que ficou sem resposta e uma amostra, e compara outra vez. Prova que: tudo o que um Posto viu confirmado existe, uma vez só e com os mesmos valores; o servidor não tem vendas nem notas de crédito que nenhum Posto pediu; repetir um pedido dá o que já existe; cada venda tem uma factura, só dela e com o mesmo total, e não há facturas a mais; vendas, facturas e notas de crédito estão numeradas sem falhas nem repetidos; a verificação de integridade não acusa nada; e cada caixa bate com o numerário vendido e devolvido. Não confere partidas contabilísticas nem stock.

Os tempos por minuto e os erros por código ficam em `relatorio-<data>.json` (os de `carga`, desde o último arranque do comando).

## Memória, ligações e disco no Windows

Numa janela de PowerShell de administrador no servidor, uma linha por minuto:

```powershell
while ($true) {
  $p = Get-Process java, postgres -ErrorAction SilentlyContinue
  [pscustomobject]@{
    Hora     = Get-Date -Format s
    JavaMB   = [math]::Round(($p | ? Name -eq java | Measure-Object WorkingSet64 -Sum).Sum / 1MB)
    PgMB     = [math]::Round(($p | ? Name -eq postgres | Measure-Object PrivateMemorySize64 -Sum).Sum / 1MB)
    Ligacoes = @(Get-NetTCPConnection -LocalPort 8443 -State Established -ErrorAction SilentlyContinue).Count
    LivreGB  = [math]::Round((Get-PSDrive C).Free / 1GB, 1)
    BaseMB   = [math]::Round((Get-ChildItem 'C:\ProgramData\GestPro Base de Dados\dados' -Recurse -File -ErrorAction SilentlyContinue | Measure-Object Length -Sum).Sum / 1MB)
  } | Export-Csv C:\carga\recursos.csv -Append -NoTypeInformation
  Start-Sleep 60
}
```

Comparar a primeira hora com a última: a memória e as ligações podem oscilar, mas não subir sem parar.

## Os 20 cortes a frio

Matar o processo **não** é um corte: não prova que o disco gravou. Tem de se cortar a corrente (tomada ou interruptor, sem UPS) ou desligar à força uma máquina virtual cuja cache de escrita se conheça. Aponte o disco e se a cache de escrita está ligada (Gestor de dispositivos > disco > Políticas).

A ferramenta só tira das metas de tempo as vendas de uma **janela de corte** que os Postos viram: começa quando a ligação é recusada, perdida ou não se chega a fazer em pelo menos metade dos Postos activos (em todos, se forem um ou dois) e acaba na primeira venda confirmada depois, ou 10 minutos depois de o servidor voltar a aceitar ligações. Só contam os Postos que estão a vender, e o que perderam há pouco. Um 503 ou um pedido lento com o servidor de pé não abre janela e conta. Para verem cortes curtos, os Postos perguntam pela saúde do servidor de 5 em 5 s. O relatório mostra a hora (UTC) e a duração de cada janela: **compare-as com os cortes anotados**; uma janela a mais, ou um corte sem janela, é para investigar. As janelas vivem só na memória do comando: se a ferramenta também for cortada, os tempos dessa corrida não servem.

Num corte de corrente não há ligação recusada: a perda só se vê quando um pedido não consegue ligar, e a janela do relatório **começa 20 a 60 s depois do corte**, conforme os Postos estejam a sondar ou presos numa venda (as vendas que esperavam continuam a sair das metas). Um reinício muito rápido pode não abrir janela nenhuma: as vendas desse corte contam, e a meta falha. Isso não esconde nada; confirme com a hora anotada. (Estes tempos vêm dos prazos da ferramenta, e não de um corte medido.)

1. A carga corre **noutro computador**: `carga ... --duracao 6h --com-cortes`.
2. Vinte vezes, em alturas ao acaso (pelo menos 5 minutos entre elas, algumas no pico e com uma cópia a correr): cortar, esperar 30 s, ligar. O serviço arranca sozinho e os Postos retomam. Anote a hora.
3. No fim, `conferir` tem de sair com 0. Aconselha-se também um `conferir` depois dos primeiros cortes, com a carga parada (Ctrl+C e voltar a correr depois).

Se, depois de um corte, o servidor não arrancar, recusar vender (`SERIES_POR_CONFIRMAR`, por exemplo) ou o `conferir` der 2, o corte falhou: não repare nada antes de guardar tudo.

Se o computador da carga também for o que se corta, os diários sobrevivem (gravam-se no disco antes de cada pedido): volte a correr `carga` e depois `conferir`.
