import { useState } from 'react';
import { Campo, CamposDePalavraPasse, Formulario, palavraPasseRepetida, Titulo } from './comum';
import { usePedir } from './contexto';

export function Conta() {
  const pedir = usePedir();
  const [mudada, setMudada] = useState(false);
  return (
    <>
      <Titulo>A minha palavra-passe</Titulo>
      {mudada && <p role="status">Palavra-passe mudada. As suas outras sessões foram terminadas.</p>}
      <Formulario
        botao="Mudar a palavra-passe"
        enviar={async (dados, formulario) => {
          setMudada(false);
          await pedir('PUT', '/sessao/palavra-passe', { actual: dados('actual'), nova: palavraPasseRepetida(dados) });
          formulario.reset();
          setMudada(true);
        }}
      >
        <Campo rotulo="Palavra-passe actual" name="actual" type="password" autoComplete="current-password" />
        <CamposDePalavraPasse rotulo="Nova palavra-passe" />
      </Formulario>
    </>
  );
}
