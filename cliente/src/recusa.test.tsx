import { screen } from '@testing-library/react';
import { useState } from 'react';
import { expect, it, vi } from 'vitest';
import { usePedir } from './contexto';
import { Recusa, type Esquemas } from './servidor';
import { abrir, comSessao, preencher } from './testes/apoio';
import { resposta, Simulador } from './testes/simulador';

// No lugar dos ecrãs, um que só mostra o que lhe chega de uma recusa: o do fecho do mês ainda não existe.
vi.mock('./Area', () => ({
  Area: function Sonda() {
    const pedir = usePedir();
    const [recusa, setRecusa] = useState<Recusa>();
    return (
      <>
        <button onClick={() => void pedir('POST', '/contabilidade/periodos/2027-01/fecho').catch(setRecusa)}>Fechar</button>
        {recusa && <output>{JSON.stringify(recusa.impedimentos)}</output>}
      </>
    );
  },
}));

it.each<[string, Esquemas['Impedimento'][] | undefined]>([
  ['traz todos', [{ codigo: 'IVA_POR_APURAR', dados: {} }, { codigo: 'MES_ANTERIOR_ABERTO', dados: { mes: '2026-12' } }]],
  ['sem nenhum é uma lista vazia', undefined],
])('os impedimentos de uma recusa chegam ao ecrã: %s', async (_, impedimentos) => {
  const simulador = new Simulador();
  comSessao(simulador);
  simulador.rotas['POST /contabilidade/periodos/{mes}/fecho'] = () =>
    resposta<Esquemas['Erro']>(409, { type: 'about:blank', title: 'x', status: 409, codigo: 'PERIODO_COM_IMPEDIMENTOS', impedimentos });
  const utilizador = abrir(simulador);
  await preencher(utilizador, { 'Nome de utilizador': 'ana', 'Palavra-passe': 'palavra-secreta-1' });
  await utilizador.click(screen.getByRole('button', { name: 'Entrar' }));
  await utilizador.click(await screen.findByRole('button', { name: 'Fechar' }));
  expect(await screen.findByRole('status')).toHaveTextContent(JSON.stringify(impedimentos ?? []));
});
