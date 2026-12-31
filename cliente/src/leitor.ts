import { useEffect, useRef } from 'react';

/** Entre duas teclas de um leitor passam poucos milissegundos; entre as de uma pessoa, mais. */
const PAUSA_MAXIMA_MS = 50;
const MINIMO = 3;

type Campo = HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement;

const campoDe = (alvo: EventTarget | null) =>
  alvo instanceof HTMLTextAreaElement ||
  alvo instanceof HTMLSelectElement ||
  (alvo instanceof HTMLInputElement && !['checkbox', 'radio', 'button', 'submit'].includes(alvo.type))
    ? alvo
    : undefined;

/** Põe o valor de antes, de forma a que o React dê por isso. */
function repor(campo: Campo, valor: string) {
  if (campo.value === valor) return;
  Object.getOwnPropertyDescriptor(Object.getPrototypeOf(campo), 'value')?.set?.call(campo, valor);
  campo.dispatchEvent(new Event(campo instanceof HTMLSelectElement ? 'change' : 'input', { bubbles: true }));
}

/**
 * O leitor de códigos é um teclado rápido que acaba em Enter. Apanha-se na janela inteira, esteja o foco onde
 * estiver; o que ele escreveu num campo sai de lá, e o Enter não carrega em botões nem envia formulários.
 */
export function useLeitor(lido: (codigo: string) => void) {
  const aoLer = useRef(lido);
  useEffect(() => void (aoLer.current = lido));
  useEffect(() => {
    let texto = '';
    let ultima = 0;
    let campo: Campo | undefined;
    let antes = '';
    function tecla(evento: KeyboardEvent) {
      if (evento.key === 'Shift') return;
      // A hora da tecla, e não a de quando se trata: uma pausa da janela não parte a leitura.
      const agora = evento.timeStamp;
      const seguida = agora - ultima <= PAUSA_MAXIMA_MS;
      ultima = agora;
      if (evento.key === 'Enter') {
        if (seguida && texto.length >= MINIMO) {
          evento.preventDefault();
          evento.stopPropagation();
          if (campo) repor(campo, antes);
          aoLer.current(texto);
        }
        texto = '';
        return;
      }
      if (evento.key.length !== 1 || evento.ctrlKey || evento.metaKey) {
        texto = '';
        return;
      }
      if (!seguida || !texto) {
        texto = '';
        // Antes de a primeira tecla entrar no campo.
        campo = campoDe(evento.target);
        antes = campo?.value ?? '';
      }
      texto += evento.key;
    }
    window.addEventListener('keydown', tecla, true);
    return () => window.removeEventListener('keydown', tecla, true);
  }, []);
}
