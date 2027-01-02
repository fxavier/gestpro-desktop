/** Os documentos contam os dias de Maputo, que está sempre duas horas à frente de UTC, seja qual for o relógio do Posto. */
const DESVIO_MS = 2 * 3_600_000;

/** A hora de Maputo na forma ISO, sem o «Z» verdadeiro: só para cortar o dia e as horas. */
const emMaputo = (instante: string) => new Date(Date.parse(instante) + DESVIO_MS).toISOString();

/** O valor de um campo datetime-local. */
export const paraCampo = (instante: string) => (instante ? emMaputo(instante).slice(0, 16) : '');

export function doCampo(valor: string) {
  const instante = new Date(`${valor}+02:00`);
  return Number.isNaN(instante.getTime()) ? '' : instante.toISOString();
}

/** O dia, «AAAA-MM-DD», daqui a tantos dias. */
export const diaMais = (instante: string, dias: number) =>
  instante ? emMaputo(new Date(Date.parse(instante) + dias * 86_400_000).toISOString()).slice(0, 10) : '';

/** O dia escolhido à hora da emissão: com zero dias de prazo, o vencimento não fica antes dela. */
export function instanteNoDia(dia: string, emissao: string) {
  const instante = new Date(Date.parse(`${dia}T${emMaputo(emissao).slice(11)}`) - DESVIO_MS);
  return Number.isNaN(instante.getTime()) ? '' : instante.toISOString();
}

export const dia = (instante: string) => new Date(instante).toLocaleDateString('pt-PT', { timeZone: 'Africa/Maputo' });

export const hora = (instante: string) =>
  new Date(instante).toLocaleTimeString('pt-PT', { timeZone: 'Africa/Maputo', hour: '2-digit', minute: '2-digit' });

export const diaEHora = (instante: string) =>
  new Date(instante).toLocaleString('pt-PT', { timeZone: 'Africa/Maputo', dateStyle: 'short', timeStyle: 'short' });

/** O instante em que um dia começa em Maputo: uma data sem hora vai sempre igual, e nada do mesmo dia lhe fica antes. */
export const inicioDoDia = (valor: string) => (valor ? doCampo(`${valor}T00:00`) : '');

/** Um dia do contrato, «AAAA-MM-DD». */
export const diaCivil = (valor: string) => dia(inicioDoDia(valor));

/** Um dia do contrato, sem horas: «2027-02-28» é «28/02/2027». */
export const porExtenso = (data: string) => dia(`${data}T12:00:00Z`);

/** «2027-02» é «fevereiro de 2027». */
export const mesPorExtenso = (mes: string) =>
  new Date(`${mes}-01T12:00:00Z`).toLocaleDateString('pt-PT', { timeZone: 'Africa/Maputo', month: 'long', year: 'numeric' });

/** O último dia de um mês: o de «2027-02» é «2027-02-28». */
export const ultimoDia = (mes: string) => {
  const [ano = 0, numero = 0] = mes.split('-').map(Number);
  return new Date(Date.UTC(ano, numero, 0)).toISOString().slice(0, 10);
};
