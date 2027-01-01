import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { BotaoDeGravar, Campo, Formulario } from './comum';
import { useIndisponivel } from './consultas';
import { usePedir, useSessao } from './contexto';
import { opcionais } from './formularios';
import { Registos, SubTitulo } from './Registos';
import type { Esquemas } from './servidor';

/** Para onde vai a venda de um produto cuja categoria não diz outra. */
const CONTA_POR_OMISSAO = '711';

export function Categorias() {
  const pedir = usePedir();
  const consultas = useQueryClient();
  const { pode } = useSessao();
  const razao = useIndisponivel('gravar');
  const [aberta, setAberta] = useState<Esquemas['Categoria']>();
  const [feito, setFeito] = useState('');
  return (
    <>
      <Registos<Esquemas['Categoria']>
        titulo="Categorias"
        singular="categoria"
        novo="Nova"
        caminho="/categorias"
        lista={{ pesquisavel: false }}
        permissoes={{ criar: 'produtos:criar', editar: 'produtos:editar', activacao: 'produtos:editar' }}
        colunas={[
          ['Nome', (c) => c.nome],
          ['Descrição', (c) => c.descricao],
          ['Conta de vendas', (c) => c.contaVendas ?? `${CONTA_POR_OMISSAO} (a habitual)`],
        ]}
        acoes={
          pode('financas:configurar')
            ? (c) => (
                <>
                  <BotaoDeGravar
                    className="secundario"
                    razao={razao}
                    aria-label={`Conta de vendas de ${c.nome}`}
                    onClick={() => {
                      setFeito('');
                      setAberta(c);
                    }}
                  >
                    Conta de vendas
                  </BotaoDeGravar>{' '}
                </>
              )
            : undefined
        }
        corpo={(dados) => ({ nome: dados('nome').trim(), ...opcionais(dados, 'descricao') })}
        campos={(c) => (
          <>
            <Campo rotulo="Nome" name="nome" defaultValue={c?.nome} maxLength={100} />
            <Campo rotulo="Descrição" name="descricao" defaultValue={c?.descricao} maxLength={500} />
          </>
        )}
      />
      {feito && <p role="status">{feito}</p>}
      {aberta && (
        <section key={aberta.id} aria-label={`Conta de vendas de ${aberta.nome}`}>
          <SubTitulo focar>Conta de vendas de {aberta.nome}</SubTitulo>
          <Formulario
            botao="Gravar a conta"
            indisponivel={razao}
            desistir={{ botao: 'Cancelar', aoDesistir: () => setAberta(undefined) }}
            enviar={async (dados) => {
              await pedir('PUT', `/categorias/${aberta.id}/conta-vendas`, opcionais(dados, 'conta'));
              setAberta((actual) => (actual?.id === aberta.id ? undefined : actual));
              setFeito('Conta de vendas gravada.');
              await consultas.invalidateQueries();
            }}
          >
            <Campo
              rotulo="Conta de vendas"
              name="conta"
              inputMode="numeric"
              defaultValue={aberta.contaVendas}
              maxLength={10}
              ajuda={`Uma conta de vendas (71) que aceite lançamentos. Vazia, usa-se a ${CONTA_POR_OMISSAO}. Vale para o que se emitir a partir de agora.`}
            />
          </Formulario>
        </section>
      )}
    </>
  );
}
