import { createContext, useContext, useState, type ReactNode } from 'react';
import { Link } from '@tanstack/react-router';
import { aviso, Erro, Titulo, useAccao } from './comum';
import { useDescargas, useSessao } from './contexto';
import { codigoDaFalha } from './servidor';

interface EstadoDaExportacao {
  aDecorrer: boolean;
  erro: unknown;
  ficheiro: string;
  exportar: () => void;
}

const ContextoExportacao = createContext<EstadoDaExportacao | null>(null);

/** Por cima dos ecrãs: pode demorar muito, e quem volta tem de saber como acabou. */
export function ProvedorDaExportacao({ children }: { children: ReactNode }) {
  const { exportacao } = useDescargas();
  const { aDecorrer, erro, executar } = useAccao();
  const [ficheiro, setFicheiro] = useState('');
  const exportar = () => {
    if (aDecorrer) return;
    void executar(async () => {
      setFicheiro('');
      try {
        setFicheiro(await exportacao());
      } catch (falha) {
        throw codigoDaFalha(falha) === 'SERVIDOR_INACESSIVEL'
          ? aviso('A ligação ao servidor caiu e a exportação não ficou guardada. Exporte outra vez.')
          : falha;
      }
    });
  };
  return <ContextoExportacao value={{ aDecorrer, erro, ficheiro, exportar }}>{children}</ContextoExportacao>;
}

/** O servidor recusa os outros, e uma sessão por PIN. */
export function usePodeExportar() {
  const { pode, porPin } = useSessao();
  return !porPin && pode('core_tenancy:configurar');
}

/** Onde se exporta, ou quem o pode fazer. */
export function OndeExportar() {
  return usePodeExportar() ? (
    <>
      Para levar os dados para fora do GestPro, vá a <Link to="/exportacao">Exportar os dados</Link>.
    </>
  ) : (
    'Um administrador pode exportar os dados todos.'
  );
}

export function Exportacao() {
  const estado = useContext(ContextoExportacao);
  if (!estado || !usePodeExportar()) return null;
  const { aDecorrer, erro, ficheiro, exportar } = estado;
  return (
    <>
      <Titulo>Exportar os dados</Titulo>
      <p>
        Guarda neste computador, na pasta das Transferências, um ficheiro zip com tudo o que é da empresa: clientes,
        fornecedores, produtos, stock, facturas e notas com os PDF guardados, recebimentos, caixa, vendas do POS,
        contabilidade, utilizadores e auditoria. São ficheiros CSV, que o Excel abre, e um LEIA-ME que explica cada um.
      </p>
      <p>Pode exportar sempre, mesmo sem Licença ou com a Instalação em Leitura.</p>
      <p className="aviso">
        Não é uma cópia de segurança e não serve para repor o GestPro: para isso há as{' '}
        <Link to="/copias">Cópias de segurança</Link>. Também não é um ficheiro oficial da AT.
      </p>
      <p className="aviso">
        O ficheiro não está cifrado e tem dados pessoais de clientes, fornecedores e trabalhadores. Guarde-o num sítio
        seguro e entregue-o só a quem precisa. Fica na auditoria quem exportou e quando.
      </p>
      <Erro erro={erro} />
      {/* Sem `disabled`, que tirava o foco. */}
      <button type="button" aria-disabled={aDecorrer || undefined} onClick={exportar}>
        Exportar tudo
      </button>
      {aDecorrer && (
        <p role="status">
          A exportar… Com muitos documentos pode demorar vários minutos. Pode mudar de ecrã e continuar a trabalhar, mas
          não saia nem feche o GestPro.
        </p>
      )}
      {ficheiro && <p role="status">Ficheiro guardado em {ficheiro}</p>}
    </>
  );
}
