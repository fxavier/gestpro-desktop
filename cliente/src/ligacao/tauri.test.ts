import { clearMocks, mockIPC } from '@tauri-apps/api/mocks';
import { afterEach, expect, it } from 'vitest';
import { ligacaoTauri } from './tauri';

afterEach(clearMocks);

it('chama os três comandos com os argumentos do contrato', async () => {
  const chamadas: unknown[] = [];
  mockIPC((comando, argumentos) => {
    chamadas.push([comando, argumentos]);
    return comando === 'pedir' ? { estado: 200, corpo: { ok: true } } : null;
  });
  const pedido = { metodo: 'GET', caminho: '/saude' } as const;
  const ligacao = { endereco: 'https://127.0.0.1:8443', impressaoDigital: 'a'.repeat(64) };

  expect(await ligacaoTauri.pedir(pedido)).toEqual({ estado: 200, corpo: { ok: true } });
  expect(await ligacaoTauri.obterLigacao()).toBeNull();
  await ligacaoTauri.definirLigacao(ligacao);

  expect(chamadas).toEqual([
    ['pedir', { pedido }],
    ['obter_ligacao', {}],
    ['definir_ligacao', { ligacao }],
  ]);
});
