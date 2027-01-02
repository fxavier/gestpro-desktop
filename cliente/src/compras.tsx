import { useQueryClient } from '@tanstack/react-query';
import { useId, useState, type ComponentProps, type ReactNode } from 'react';
import { Campo, Dados, Formulario } from './comum';
import { usePedir } from './contexto';
import { emCentimos, emDinheiro } from './dinheiro';
import { recusaDoCampo } from './formularios';
import type { Metodo } from './ligacao/contrato';
import { diaMais } from './maputo';
import type { Esquemas } from './servidor';

/** O que os ecrãs de Compras e das contas a pagar têm em comum. */

export const QUORUNS: Record<Esquemas['NivelDeAprovacao']['quorum'], string> = {
  QUALQUER_UM: 'Basta um',
  // Metade, arredondada para cima: de dois basta um.
  MAIORIA: 'Pelo menos metade',
  TODOS: 'Todos',
};

/**
 * Uma mudança num documento. Recusada ou não, o ecrã relê-o: a resposta pode ter-se perdido com a mudança feita, e
 * outro Posto pode tê-lo mudado primeiro.
 */
export function useMudar(chave: string) {
  const pedir = usePedir();
  const consultas = useQueryClient();
  return async <T extends { id: string }>(metodo: Metodo, caminho: string, corpo?: unknown) => {
    try {
      const documento = await pedir<T>(metodo, caminho, corpo);
      consultas.setQueryData([chave, documento.id], documento);
      return documento;
    } finally {
      await consultas.invalidateQueries();
    }
  };
}

/** O que foi pedido num campo obrigatório, ou a recusa nesse campo. */
export function obrigatorio(dados: (nome: string) => string, campo: string, mensagem: string) {
  const valor = dados(campo).trim();
  if (!valor) throw recusaDoCampo(campo, mensagem);
  return valor;
}

/**
 * Uma data que o servidor recusa se for futura ou, com `validade`, se já tiver passado, e sem dizer o campo. Aqui só se
 * avisa: o relógio que conta é o dele, e o deste Posto pode estar errado. Contam-se os dias de Maputo, e não as horas.
 */
export function CampoDeData({ validade, onChange, ...campo }: Omit<ComponentProps<typeof Campo>, 'aviso'> & { validade?: boolean }) {
  const [escrita, setEscrita] = useState(campo.defaultValue);
  const dia = String(campo.value ?? escrita ?? '').slice(0, 10);
  const hoje = diaMais(new Date().toISOString(), 0);
  const aviso = validade
    ? dia && dia < hoje && 'Pelo relógio deste computador, esta validade já passou. Pode enviar, mas o servidor recusa-a se for assim.'
    : dia > hoje && 'Pelo relógio deste computador, esta data é futura. Pode enviar, mas o servidor recusa-a se for assim.';
  return (
    <Campo
      {...campo}
      aviso={aviso || undefined}
      onChange={(e) => {
        setEscrita(e.target.value);
        onChange?.(e);
      }}
    />
  );
}

/** O dinheiro de um pedido ainda por enviar, para o rever. O que não for um valor fica como se escreveu. */
export function escrito(valor: string) {
  const centimos = emCentimos(valor);
  return centimos === undefined ? valor : emDinheiro(centimos);
}

export function Cabecalhos({ nomes }: { nomes: string[] }) {
  return (
    <thead>
      <tr>
        {nomes.map((nome) => (
          <th key={nome} scope="col">
            {nome}
          </th>
        ))}
      </tr>
    </thead>
  );
}

/** Os números de todos os documentos, e não só dos que os filtros mostram. */
export function Indicadores({ titulo, linhas }: { titulo: string; linhas: [string, ReactNode][] }) {
  const id = useId();
  return (
    <section aria-labelledby={id}>
      <h2 id={id}>{titulo}</h2>
      <Dados linhas={linhas} />
    </section>
  );
}

/** Um acto que só pede um motivo: cancelar, ou fechar em falta. */
export function ComMotivo({
  rotulo,
  botao,
  razao,
  nota,
  fechar,
  enviar,
}: {
  rotulo: string;
  botao: string;
  razao?: string;
  nota?: ReactNode;
  fechar: () => void;
  enviar: (motivo: string) => Promise<void>;
}) {
  return (
    <Formulario
      botao={botao}
      indisponivel={razao}
      desistir={{ botao: 'Fechar', aoDesistir: fechar }}
      enviar={(dados) => enviar(obrigatorio(dados, 'motivo', 'Indique o motivo.'))}
    >
      {nota}
      <Campo rotulo={rotulo} name="motivo" maxLength={500} />
    </Formulario>
  );
}

/** As opções de uma lista de escolha, a partir dos nomes que o ecrã dá a cada valor do contrato. */
export function Opcoes({ nomes }: { nomes: Record<string, string> }) {
  return Object.entries(nomes).map(([valor, nome]) => (
    <option key={valor} value={valor}>
      {nome}
    </option>
  ));
}

/** Um prazo em dias, como o contrato o aceita. */
export function diasDe(dados: (nome: string) => string, campo: string) {
  const texto = dados(campo).trim();
  if (!/^\d{1,3}$/.test(texto) || Number(texto) < 1 || Number(texto) > 365) throw recusaDoCampo(campo, 'Um número inteiro de 1 a 365.');
  return Number(texto);
}
