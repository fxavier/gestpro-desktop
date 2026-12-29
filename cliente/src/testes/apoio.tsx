import { render, screen } from '@testing-library/react';
import userEvent, { type UserEvent } from '@testing-library/user-event';
import { Aplicacao } from '../Aplicacao';
import { ADMIN, LICENCA_VALIDA, modulos, resposta, Simulador } from './simulador';
import type { components } from '../api/esquema';

export const abrir = (simulador: Simulador) => {
  const utilizador = userEvent.setup();
  render(<Aplicacao ligacao={simulador} />);
  return utilizador;
};

export function comSessao(simulador: Simulador, quem: components['schemas']['UtilizadorAutenticado'] = ADMIN) {
  let numero = 0;
  simulador.rotas['POST /sessao'] = () =>
    resposta(201, { testemunho: `testemunho-${++numero}`, expiraEm: '2027-01-01T20:00:00Z', utilizador: quem });
  simulador.rotas['GET /sessao'] = () => resposta(200, quem);
  simulador.rotas['DELETE /sessao'] = () => resposta(204);
  simulador.rotas['GET /modulos'] ??= () => resposta(200, modulos());
  simulador.rotas['GET /licenca'] ??= () => resposta(200, LICENCA_VALIDA);
}

export async function preencher(utilizador: UserEvent, campos: Record<string, string>) {
  for (const [rotulo, valor] of Object.entries(campos)) {
    const campo = await screen.findByLabelText(rotulo);
    await utilizador.clear(campo);
    await utilizador.type(campo, valor);
  }
}

export async function entrar(utilizador: UserEvent) {
  await preencher(utilizador, { 'Nome de utilizador': 'ana', 'Palavra-passe': 'palavra-secreta-1' });
  await utilizador.click(screen.getByRole('button', { name: 'Entrar' }));
  await screen.findByRole('button', { name: 'Sair' });
}
