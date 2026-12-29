import { render, screen } from '@testing-library/react';
import { expect, it } from 'vitest';
import { Aplicacao } from './Aplicacao';

it('abre no ecrã inicial', async () => {
  render(<Aplicacao />);
  expect(await screen.findByRole('heading', { name: 'GestPro' })).toBeVisible();
});
