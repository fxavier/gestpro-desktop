import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { Aplicacao } from './Aplicacao';
import { ligacaoTauri } from './ligacao/tauri';
import './estilo.css';

const raiz = document.getElementById('raiz');
if (!raiz) throw new Error('Falta o elemento #raiz');
createRoot(raiz).render(
  <StrictMode>
    <Aplicacao ligacao={ligacaoTauri} />
  </StrictMode>,
);
