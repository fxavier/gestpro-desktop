import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { Aplicacao } from './Aplicacao';

const raiz = document.getElementById('raiz');
if (!raiz) throw new Error('Falta o elemento #raiz');
createRoot(raiz).render(
  <StrictMode>
    <Aplicacao />
  </StrictMode>,
);
