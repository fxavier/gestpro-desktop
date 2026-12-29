import { act, renderHook } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import { useJaPassou } from './tempo';

it('um prazo mais longe do que o setTimeout aceita não dispara já nem se perde', async () => {
  vi.useFakeTimers();
  const atrasos = vi.spyOn(globalThis, 'setTimeout');
  try {
    const dias40 = 40 * 86_400_000;
    const instante = new Date(Date.now() + dias40).toISOString();
    const desde = Date.now();
    const { result } = renderHook(() => useJaPassou(instante, desde));
    // Acima de 2^31-1 ms o navegador dispara de imediato, vezes sem conta.
    expect(Math.max(...atrasos.mock.calls.map(([, atraso]) => atraso ?? 0))).toBe(2 ** 31 - 1);
    await act(() => vi.advanceTimersByTimeAsync(dias40 - 1000));
    expect(result.current).toBe(false);
    await act(() => vi.advanceTimersByTimeAsync(1000));
    expect(result.current).toBe(true);
  } finally {
    atrasos.mockRestore();
    vi.useRealTimers();
  }
});
