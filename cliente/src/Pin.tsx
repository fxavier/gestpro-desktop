import { useState } from 'react';
import { aviso, Campo, Formulario, Titulo } from './comum';
import { usePedir } from './contexto';
import type { Esquemas } from './servidor';

export function MeuPin() {
  const pedir = usePedir();
  const [feito, setFeito] = useState(false);
  return (
    <>
      <Titulo>O meu PIN</Titulo>
      <p>
        O PIN serve para entrar e trocar de operador num Posto, só para o POS, e para aprovar o que um colega não pode
        fazer sozinho.
      </p>
      {feito && <p role="status">PIN definido.</p>}
      <Formulario
        botao="Definir o PIN"
        enviar={async (dados, formulario) => {
          const palavraPasse = dados('actual');
          const pin = dados('pin');
          const repetido = dados('repetido');
          setFeito(false);
          // O PIN apaga-se do ecrã a cada tentativa.
          formulario.querySelectorAll<HTMLInputElement>('[inputmode="numeric"]').forEach((c) => (c.value = ''));
          if (pin !== repetido) throw aviso('Os PIN não são iguais.');
          await pedir('PUT', '/sessao/pin', { palavraPasse, pin } satisfies Esquemas['DefinicaoDePin']);
          formulario.reset();
          setFeito(true);
        }}
      >
        <Campo rotulo="Palavra-passe actual" name="actual" type="password" autoComplete="current-password" />
        <Campo
          rotulo="Novo PIN"
          name="pin"
          type="password"
          inputMode="numeric"
          maxLength={6}
          ajuda="4 a 6 algarismos, sem repetidos nem sequências"
        />
        <Campo rotulo="Repetir o PIN" name="repetido" type="password" inputMode="numeric" maxLength={6} />
      </Formulario>
    </>
  );
}
