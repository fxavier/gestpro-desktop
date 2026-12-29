import { expect, it } from 'vitest';
import { resposta, Simulador } from './simulador';

/** Quem verifica é o tsc: se um destes passar a compilar, a directiva fica a mais e o lint falha. */
it('o simulador não aceita campos que o contrato não tem', () => {
  const simulador = new Simulador();
  // @ts-expect-error «baseDeDados» não existe em Saude
  simulador.rotas['GET /saude'] = () => resposta(200, { servidor: 'OK', baseDeDados: 'OK', versao: '0.1.0' });
  // @ts-expect-error «precisaAdministrador» não existe na resposta de /arranque
  simulador.rotas['GET /arranque'] = () => resposta(200, { precisaAdministrador: true });
  expect(simulador).toBeDefined();
});
