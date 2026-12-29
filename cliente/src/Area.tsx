import { useSessao } from './contexto';

export function Area() {
  const { utilizador, sair } = useSessao();
  return (
    <>
      <header>
        <span>{utilizador.nome}</span>
        <button type="button" onClick={() => void sair()}>
          Sair
        </button>
      </header>
    </>
  );
}
