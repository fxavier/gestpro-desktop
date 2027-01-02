import { Fragment, useId, useState } from 'react';
import { Campo, Escolha, Formulario } from './comum';
import { Cabecalhos, obrigatorio, QUORUNS } from './compras';
import { useIndisponivel, useOferece } from './consultas';
import { useSessao } from './contexto';
import { opcionais } from './formularios';
import { diaEHora } from './maputo';
import type { Esquemas } from './servidor';

type Nivel = Esquemas['NivelDeAprovacao'];

const porDecidir = (n: Nivel) => n.aprovadores.filter((a) => !n.decisoes.some((d) => d.por === a.id));

function quemFalta(n: Nivel) {
  const nomes = porDecidir(n).map((a) => a.nome).join(', ');
  if (n.quorum === 'QUALQUER_UM') return `Falta decidir um destes: ${nomes}`;
  return n.quorum === 'TODOS' ? `Falta decidir: ${nomes}` : `Tem de aprovar pelo menos metade. Ainda não decidiram: ${nomes}`;
}

/** A aprovação de uma requisição ou de um pedido: quem já decidiu, quem falta e, se for a vez de quem vê, a decisão. */
export function Aprovacao({
  niveis,
  decidir,
}: {
  niveis: Nivel[];
  decidir: (decisao: Esquemas['DecisaoDeAprovacao']) => Promise<void>;
}) {
  const id = useId();
  const { utilizador } = useSessao();
  const oferece = useOferece('COMPRAS');
  const razao = useIndisponivel('gravar', 'COMPRAS');
  const corrente = niveis.find((n) => n.corrente);
  const eAVezDele = !!corrente && porDecidir(corrente).some((a) => a.id === utilizador.id) && oferece('compras:aprovacao:decidir');
  // Aberto, fica: se outro decidiu primeiro, é aqui que se lê a recusa.
  const [aDecidir, setADecidir] = useState<number>();
  if (eAVezDele && aDecidir !== corrente.nivel) setADecidir(corrente.nivel);
  if (!niveis.length) return null;
  return (
    <section aria-labelledby={id}>
      <h2 id={id}>Aprovação</h2>
      <div className="tabela">
        <table aria-label="Níveis de aprovação">
          <Cabecalhos nomes={['Nível', 'Quem aprova', 'Decisões', 'Situação']} />
          <tbody>
            {niveis.map((n) => (
              <tr key={n.nivel}>
                <th scope="row">
                  {n.nivel}. {n.nome}
                </th>
                <td>
                  {QUORUNS[n.quorum]}: {n.aprovadores.map((a) => a.nome).join(', ')}
                </td>
                <td>
                  {n.decisoes.map((d) => (
                    <div key={d.por}>
                      {n.aprovadores.find((a) => a.id === d.por)?.nome} {d.aprovada ? 'aprovou' : 'rejeitou'} em {diaEHora(d.em)}
                      {d.observacoes && `: ${d.observacoes}`}
                    </div>
                  ))}
                </td>
                <td>{n.corrente && quemFalta(n)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {aDecidir !== undefined && (
        <section aria-label="A sua decisão">
          <h3>A sua decisão</h3>
          <Formulario
            botao="Registar decisão"
            indisponivel={razao}
            enviar={async (dados) => {
              const aprovada = obrigatorio(dados, 'aprovada', 'Escolha a decisão.') === 'sim';
              if (!aprovada) obrigatorio(dados, 'observacoes', 'Diga porque rejeita.');
              await decidir({ nivel: aDecidir, aprovada, ...opcionais(dados, 'observacoes') });
              setADecidir(undefined);
            }}
          >
            {/* A chave esvazia os campos ao mudar de nível; fica fora dela o formulário, com a recusa por ler. */}
            <Fragment key={aDecidir}>
              <Escolha rotulo="Decisão" name="aprovada" defaultValue="">
                <option value="">Escolha…</option>
                <option value="sim">Aprovar</option>
                <option value="nao">Rejeitar</option>
              </Escolha>
              <Campo rotulo="Observações da decisão" name="observacoes" maxLength={2000} ajuda="Obrigatórias para rejeitar. Uma rejeição acaba com o documento." />
            </Fragment>
          </Formulario>
        </section>
      )}
    </section>
  );
}
