import { Campo } from './comum';
import { opcionais } from './formularios';
import { Registos } from './Registos';
import type { Esquemas } from './servidor';

export function Armazens() {
  return (
    <Registos<Esquemas['Armazem']>
      titulo="Armazéns"
      singular="armazém"
      caminho="/armazens"
      modulo="INVENTARIO"
      lista={{ pesquisavel: false }}
      permissoes={{ criar: 'inventario:configurar', editar: 'inventario:configurar', activacao: 'inventario:configurar' }}
      colunas={[
        ['Código', (a) => a.codigo],
        ['Nome', (a) => a.nome],
        ['Endereço', (a) => a.endereco],
      ]}
      corpo={(dados) => ({ codigo: dados('codigo').trim(), nome: dados('nome').trim(), ...opcionais(dados, 'endereco') })}
      campos={(a) => (
        <>
          <Campo
            rotulo="Código"
            name="codigo"
            defaultValue={a?.codigo}
            maxLength={20}
            readOnly={!!a}
            ajuda={a && 'O código de um armazém não muda.'}
          />
          <Campo rotulo="Nome" name="nome" defaultValue={a?.nome} maxLength={100} />
          <Campo rotulo="Endereço" name="endereco" defaultValue={a?.endereco} maxLength={200} />
        </>
      )}
    />
  );
}
