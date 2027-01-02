import type { components } from './api/esquema';
import type { CodigoFalhaLigacao } from './ligacao/contrato';

export type Esquemas = components['schemas'];
export type CodigoErro = Esquemas['CodigoErro'];

/** O mesmo em todas as instalações. Ninguém lhe pode cobrar: o servidor recusa notas de débito e anular o que pagou. */
export const CONSUMIDOR_FINAL = '00000000-0000-4000-8000-000000000999';

/** O servidor respondeu e recusou. */
export class Recusa extends Error {
  constructor(
    readonly estado: number,
    readonly codigo?: CodigoErro,
    readonly campos: Record<string, string> = {},
    readonly detalhes: Record<string, string> = {},
    /** Só com PERIODO_COM_IMPEDIMENTOS. */
    readonly impedimentos: Esquemas['Impedimento'][] = [],
  ) {
    super(codigo ?? `HTTP ${estado}`);
  }
}

export const RELOGIO_CERTO =
  'Se o relógio estiver certo, o que está errado é o último instante visto: peça-nos um ficheiro .desbloqueio.';

/** Os tipos obrigam a uma mensagem por código: um código novo no contrato não compila sem ela. */
export const MENSAGENS_ERRO: Record<CodigoErro, string> = {
  PEDIDO_INVALIDO: 'Há dados em falta ou inválidos. Corrija os campos indicados.',
  NAO_ENCONTRADO: 'O que pediu não foi encontrado no servidor.',
  ERRO_INTERNO: 'Ocorreu um erro no servidor. Tente de novo; se continuar, contacte o suporte.',
  BASE_DADOS_INDISPONIVEL: 'A base de dados do servidor não está disponível.',
  SESSAO_INVALIDA: 'A sessão terminou. Entre novamente.',
  CREDENCIAIS_INVALIDAS: 'Nome de utilizador ou palavra-passe errados.',
  CONTA_BLOQUEADA:
    'Esta conta está bloqueada por demasiadas tentativas falhadas. Desbloqueia-se sozinha ao fim de 15 minutos; tente então de novo.',
  CODIGO_ARRANQUE_INVALIDO:
    'O código de arranque não está certo. Leia-o no ficheiro «arranque/codigo-administrador.txt», na pasta de dados do servidor.',
  ARRANQUE_JA_FEITO: 'Esta Instalação já tem administrador. Entre com a sua conta.',
  CODIGO_RECUPERACAO_INVALIDO: 'O Código de recuperação não está certo.',
  SEM_PERMISSAO: 'Não tem permissão para esta operação.',
  NOME_UTILIZADOR_EM_USO: 'Já existe um utilizador com esse nome de utilizador.',
  ULTIMO_ADMINISTRADOR: 'A Instalação tem de manter pelo menos um administrador activo.',
  LIMITE_DE_UTILIZADORES: 'A Licença não permite mais utilizadores activos.',
  INSTALACAO_EM_LEITURA: 'A Instalação está em Leitura: pode consultar, mas não iniciar nem emitir. Um administrador exporta tudo em «Exportar os dados».',
  RELOGIO_RECUADO: `O relógio do servidor está atrasado. Acerte-o para voltar a emitir. ${RELOGIO_CERTO}`,
  MODULO_DESLIGADO: 'Este módulo está desligado.',
  MODULO_INDISPONIVEL: 'Este módulo não está disponível nesta Instalação.',
  MODULO_EM_LEITURA: 'Este módulo está em Leitura: só pode consultar. Um administrador exporta tudo em «Exportar os dados».',
  MODULO_COM_DEPENDENTES: 'Há módulos ligados que precisam deste. Desligue-os primeiro.',
  MODULO_SEM_DIREITO: 'A Licença não inclui este módulo.',
  MODULO_DEPENDENCIA_INACTIVA: 'Falta activar um módulo de que este depende.',
  NUCLEO_NAO_SE_DESLIGA: 'O Núcleo está sempre activo e não se desliga.',
  LICENCA_ILEGIVEL: 'O ficheiro não é legível ou está incompleto. Peça que lho enviem de novo.',
  CHAVE_DESCONHECIDA: 'O ficheiro não foi emitido para este produto, ou o GestPro está desactualizado.',
  ASSINATURA_INVALIDA: 'O ficheiro foi alterado ou não é autêntico. Importe o ficheiro original.',
  VERSAO_NAO_SUPORTADA: 'O ficheiro exige uma versão mais recente do GestPro.',
  SEM_VALIDADE: 'A Licença do ficheiro não tem data de fim.',
  OUTRA_INSTALACAO: 'O ficheiro pertence a outra Instalação. Envie os dados do pedido de licença desta.',
  REVISAO_INFERIOR: 'Já foi aplicada uma Revisão mais recente da Licença.',
  REVISAO_EM_CONFLITO: 'Já foi aplicada outra Licença com a mesma Revisão. Peça uma Revisão nova.',
  DESBLOQUEIO_JA_USADO: 'Este ficheiro de desbloqueio já foi usado. Peça um novo.',
  EMPRESA_POR_PREENCHER: 'Faltam os dados da empresa. O administrador tem de os preencher antes de emitir.',
  NUIT_EM_USO: 'Já existe um cliente com esse NUIT.',
  SKU_EM_USO: 'Já existe um produto com esse código.',
  CLIENTE_NAO_ATIVO: 'O cliente está desactivado e não pode receber facturas a crédito.',
  TAXA_IVA_SEM_VIGENCIA: 'A taxa de IVA não está em vigor nessa data.',
  MOTIVO_ISENCAO_EM_FALTA: 'Uma linha com IVA a 0% tem de indicar o motivo de isenção ou de não sujeição.',
  DESCONTO_EXCEDE_A_LINHA: 'O desconto não pode exceder o valor da linha.',
  VENCIMENTO_ANTERIOR_A_EMISSAO: 'A data de vencimento não pode ser anterior à de emissão.',
  SERIE_NAO_ENCONTRADA: 'Não há série de documentos para o ano dessa data.',
  DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE: 'A data é anterior à do último documento da série.',
  PDF_POR_GERAR: 'O documento foi emitido, mas o PDF ainda não pôde ser gerado. Tente de novo.',
  VALOR_DEMASIADO_GRANDE: 'O valor é demasiado grande.',
  FATURA_JA_EMITIDA: 'Esta factura já foi emitida com outros dados. Consulte-a antes de emitir de novo.',
  PDF_ALTERADO: 'O PDF guardado falta ou foi alterado. Reponha-o a partir de uma cópia de segurança.',
  FATURA_ALTERADA: 'A fatura foi alterada na base de dados depois de emitida. Reponha-a a partir de uma cópia de segurança.',
  SERIE_INCOMPLETA: 'A série de facturas foi alterada na base de dados. Reponha-a a partir de uma cópia de segurança.',
  CATEGORIA_EM_USO: 'Já existe uma categoria com esse nome.',
  CODIGO_BARRAS_EM_USO: 'Já existe um produto com esse código de barras.',
  CONTA_VENDAS_INVALIDA: 'A conta tem de ser de vendas (71) e aceitar lançamentos.',
  ARMAZEM_EM_USO: 'Já existe um armazém com esse código.',
  ARMAZEM_INACTIVO: 'O armazém está desactivado.',
  LIMITE_DE_ARMAZENS: 'A Licença não permite mais armazéns activos.',
  PRODUTO_SEM_STOCK: 'Este produto não controla stock.',
  STOCK_INICIAL_REPETIDO: 'Este produto já tem stock inicial neste armazém. Para o corrigir, faça uma contagem.',
  STOCK_INSUFICIENTE: 'Não há stock suficiente.',
  MOVIMENTO_JA_REGISTADO: 'Este movimento já foi registado com outros dados.',
  CONTAGEM_EM_ABERTO: 'Já há uma contagem aberta neste armazém.',
  CONTAGEM_NAO_ABERTA: 'A contagem já não está aberta.',
  CONTAGEM_POR_RECONCILIAR: 'A contagem ainda não foi reconciliada.',
  ITEM_POR_CONTAR: 'Conte o produto antes de justificar a diferença.',
  ITENS_PENDENTES: 'Ainda há produtos por contar.',
  DISCREPANCIA_SEM_APROVACAO: 'Há diferenças acima do limite. Precisam da aprovação de um responsável.',
  TERMINAL_EM_USO: 'Já existe um Terminal POS com esse código.',
  TERMINAL_INACTIVO: 'O Terminal POS está desactivado.',
  TERMINAL_COM_CAIXA_ABERTO: 'Este Terminal POS já tem o caixa aberto.',
  SESSAO_CAIXA_FECHADA: 'O caixa já não está aberto.',
  SESSAO_CAIXA_DE_OUTRO: 'Só o responsável pelo caixa, ou quem tenha essa permissão, o pode fechar.',
  CAIXA_COM_MOVIMENTOS: 'O caixa já tem movimentos: não se cancela, fecha-se.',
  SALDO_DE_CAIXA_INSUFICIENTE: 'O caixa não tem esse dinheiro.',
  OPERACAO_JA_REGISTADA: 'Esta operação já foi registada com outros dados.',
  PAGAMENTO_EXCEDE_SALDO: 'O valor é maior do que o que está em aberto.',
  PAGAMENTO_ANTERIOR_A_EMISSAO: 'A data do pagamento não pode ser anterior à do documento.',
  MEIO_PAGAMENTO_SEM_PERMISSAO: 'Não tem permissão para este meio de pagamento.',
  CONTA_BANCARIA_INVALIDA: 'Escolha uma conta bancária activa e adequada ao meio de pagamento.',
  RECEBIMENTO_JA_ANULADO: 'Este recebimento já foi anulado.',
  RECEBIMENTO_JA_DEVOLVIDO: 'O dinheiro deste recebimento já foi devolvido por uma nota de crédito.',
  NC_EXCEDE_FATURA: 'A nota de crédito passa do que ainda se pode creditar nesta factura.',
  NOTA_ANTERIOR_A_FATURA: 'A nota não pode ter data anterior à da factura.',
  DEVOLUCAO_SEM_MEIO: 'Há dinheiro a devolver: indique como.',
  NOTA_JA_TERMINADA: 'Esta nota já foi liquidada ou cancelada.',
  CONTA_CREDITO_INVALIDA: 'Indique uma conta adequada à natureza da nota de débito.',
  FATURA_DE_OUTRO_CLIENTE: 'A factura é de outro cliente.',
  CLIENTE_COM_DIVIDA: 'O cliente tem documentos por pagar e não pode ser desactivado.',
  CLIENTE_TECNICO: 'O Consumidor Final não se altera nem recebe crédito.',
  FORNECEDOR_EM_USO: 'Já existe um fornecedor com esse código ou NUIT.',
  CONTA_BANCARIA_EM_USO: 'Já existe uma conta bancária com esse nome.',
  IMPORTACAO_REPETIDA: 'Este ficheiro já foi importado.',
  FICHEIRO_ILEGIVEL: 'O ficheiro não é um .csv ou .xlsx legível, ou é grande demais.',
  TERMINAL_SEM_CAIXA: 'Este Terminal POS não tem o caixa aberto.',
  TERMINAL_SEM_ARMAZEM: 'Falta dizer de que armazém vende este Terminal POS.',
  SESSAO_POS_FECHADA: 'A sessão POS já não está aberta.',
  SESSAO_POS_DE_OUTRO: 'A sessão POS é de outro operador.',
  PAGAMENTOS_NAO_BATEM_TOTAL: 'Os pagamentos não somam o total.',
  CLIENTE_OBRIGATORIO: 'Uma venda a crédito precisa de cliente.',
  PRODUTO_INACTIVO: 'O produto está desactivado.',
  VENDA_JA_ANULADA: 'Esta venda já foi anulada.',
  VENDA_COM_NOTA_CREDITO: 'A factura desta venda tem uma nota de crédito por liquidar. Liquide-a ou cancele-a primeiro.',
  POSTO_NAO_EMPARELHADO: 'Este computador não está emparelhado com o servidor.',
  CODIGO_EMPARELHAMENTO_INVALIDO: 'O código de emparelhamento está errado, já foi usado ou passou do prazo.',
  LIMITE_DE_POSTOS: 'A Licença não permite mais Postos activos.',
  POSTO_EM_USO: 'Não pode desactivar o Posto onde está a trabalhar.',
  NOME_DE_POSTO_EM_USO: 'Já existe um Posto com esse nome.',
  TERMINAL_DE_OUTRO_POSTO: 'Este Terminal POS funciona noutro Posto.',
  EXIGE_PALAVRA_PASSE: 'Para isto, entre com a palavra-passe.',
  PIN_ERRADO: 'O PIN está errado.',
  PIN_BLOQUEADO: 'O PIN está bloqueado. Entre com a palavra-passe para o desbloquear.',
  PIN_FRACO: 'Escolha um PIN sem algarismos todos iguais nem em sequência.',
  APROVACAO_NECESSARIA: 'É preciso a aprovação de um supervisor.',
  PRODUTO_COM_STOCK: 'Este produto ainda tem stock ou está a ser contado.',
  TAXAS_ILEGIVEIS: 'O ficheiro não é um pacote de taxas que se consiga ler. Peça-o outra vez.',
  PACOTE_ANTERIOR: 'Este pacote de taxas é mais antigo do que o que está em uso.',
  PACOTE_EM_CONFLITO: 'Já se importou outro pacote de taxas com este número. Contacte o suporte.',
  TAXAS_INCOMPLETAS: 'Falta a este pacote uma taxa que já existe nesta Instalação. Contacte o suporte.',
  SERIES_POR_CONFIRMAR: 'A base de dados não bate certo com o Registo externo de séries. O administrador tem de decidir as séries antes de se emitir.',
  REGISTO_DE_SERIES_INDISPONIVEL:
    'O servidor não consegue gravar o Registo externo de séries. Veja se o disco do servidor tem espaço e repita o pedido: o que já ficou gravado não se repete.',
  SEM_PROVA: 'O registo deste servidor não prova os últimos números. As séries têm de ser encerradas.',
  PAPEL_JA_REGISTADO: 'Já há uma factura registada com este número de papel.',
  TOTAL_DIFERENTE_DO_PAPEL: 'As linhas não somam o total do papel. Confira as quantidades, os preços e as taxas.',
  FATURA_SEM_PDF: 'Esta factura foi passada em papel: o documento é o papel, e não há outro para imprimir.',
  COPIAS_SEM_DESTINO: 'Falta indicar no servidor onde se guardam as cópias de segurança.',
  COPIAS_SEM_CODIGO: 'Gere um Código de recuperação novo: é com ele que se abrem as cópias de segurança.',
  COPIAS_SEM_ESCOLHA: 'Falta dizer se nós também podemos abrir as cópias de segurança, para o caso de se perder o código.',
  COPIA_EM_CURSO: 'Já está a ser feita uma cópia de segurança.',
  DESTINO_DAS_COPIAS_INDISPONIVEL: 'O destino das cópias de segurança não está acessível. Veja se o disco ou a pen estão ligados ao servidor.',
  PERIODO_PROVISORIO_INDISPONIVEL:
    'Não há um Período provisório para iniciar. Só existe num computador novo, depois de repor uma cópia que traga a Licença do anterior ainda dentro da Tolerância.',
  PERIODO_PROVISORIO_JA_USADO: 'O Período provisório desta Licença já foi usado. Peça a Licença desta Instalação.',
  EXPORTACAO_EM_CURSO: 'Já há uma exportação a decorrer, neste ou noutro Posto. Espere que acabe e exporte outra vez.',
  PERIODO_FECHADO: 'Esse mês já está fechado. Para lançar, use uma data de um mês aberto.',
  PERIODO_IVA_APURADO:
    'O IVA desse mês já está apurado. Use uma data de um mês por apurar. O apuramento só se pode estornar enquanto o mês não for declarado nem fechado.',
  PERIODO_POR_TERMINAR: 'Esse mês ainda não acabou.',
  PERIODO_COM_IMPEDIMENTOS: 'Ainda há o que acabar antes de fechar este mês.',
  PERIODO_JA_FECHADO: 'Este mês já está fechado.',
  PERIODO_NAO_FECHADO: 'Este mês não está fechado.',
  PERIODO_SEGUINTE_FECHADO: 'Há um mês mais recente fechado. Reabra primeiro esse.',
  PERIODO_JA_APURADO: 'O IVA deste mês já está apurado.',
  PERIODO_NAO_APURADO: 'O IVA deste mês não está apurado.',
  PERIODO_ANTERIOR_POR_APURAR: 'Há um mês anterior com movimentos e com o IVA por apurar. Apure primeiro esse.',
  PERIODO_SEGUINTE_APURADO: 'O IVA de um mês mais recente já está apurado.',
  IVA_JA_DECLARADO: 'A declaração do IVA deste mês já foi entregue.',
  NC_PERIODO_IVA_APURADO: 'A nota de crédito é de um mês com o IVA apurado ou fechado: não se cancela. Corrija com outro documento.',
  ND_PERIODO_IVA_APURADO: 'A nota de débito é de um mês com o IVA apurado ou fechado: não se cancela. Corrija com outro documento.',
  PRORATA_NAO_SUPORTADO: 'Há IVA dedutível neste mês, e esta versão ainda não o sabe apurar. Contacte o suporte.',
  NATUREZA_DIFERENTE:
    'Esta Instalação e a Licença não condizem: uma serve só para experimentar e a outra para trabalhar a sério. Importe a Licença certa.',
  ACTUALIZACAO_EM_CURSO: 'O servidor está a ser actualizado. Espere uns minutos e tente outra vez. Não o desligue.',
  DEMASIADAS_DESCARGAS: 'Há outros Postos a descarregar a actualização. Tente daqui a pouco.',
  LICENCA_EM_FALTA: 'Importe primeiro a Licença desta Instalação: é ela que diz se a numeração é de ensaio.',
  RENOVACAO_INDISPONIVEL: 'A renovação pela internet está desligada, ou esta versão não a tem. Importe o ficheiro da Licença.',
  DOCUMENTO_NOUTRO_ESTADO: 'O documento já não está no estado que esta operação exige.',
  CIRCUITO_EM_USO: 'Já existe um circuito com esse nome.',
  CIRCUITO_ACTIVO_REPETIDO: 'Já há um circuito activo para este tipo de documento.',
  APROVADOR_SEM_PERMISSAO: 'Um dos aprovadores está desactivado ou não pode aprovar compras.',
  APROVACAO_ENCERRADA: 'Este documento já não espera a sua decisão.',
  PEDIDO_EM_APROVACAO: 'O pedido ainda espera aprovação.',
  FORNECEDOR_INACTIVO: 'O fornecedor está desactivado.',
  COTACAO_SEM_FORNECEDORES:
    'Esta cotação não tem fornecedores, e já não se podem juntar. Cancele-a e crie outra com os fornecedores a convidar.',
  FORNECEDOR_NAO_CONVIDADO: 'Este fornecedor não foi convidado para a cotação.',
  COTACAO_VENCIDA: 'A validade da cotação já passou.',
  VENCEDOR_SEM_RESPOSTA: 'Este fornecedor ainda não respondeu.',
  COTACAO_DE_OUTRA_REQUISICAO: 'A cotação pertence a outra requisição.',
  COTACAO_INCOMPLETA: 'Este fornecedor não deu preço a todas as linhas da cotação.',
  COTACAO_JA_CONVERTIDA: 'Esta cotação já deu um pedido.',
  QUANTIDADE_EXCEDIDA: 'Recebe-se mais do que falta entregar.',
  RECEPCAO_ANTERIOR_AO_PEDIDO: 'A mercadoria não pode ter chegado antes do pedido.',
  CONTA_DEBITO_INVALIDA: 'Esta conta não serve para registar uma despesa.',
  IVA_NAO_BATE: 'A base, a taxa e o IVA não batem com o valor.',
  DOCUMENTO_DO_FORNECEDOR_REPETIDO: 'Esta factura do fornecedor já foi registada.',
  CONTA_DE_RECEPCAO: 'Esta dívida nasceu de uma recepção e não se cancela.',
  CONTA_COM_PAGAMENTOS: 'A conta já tem pagamentos.',
  CONTA_A_PAGAR_TERMINADA: 'Esta conta já foi paga ou cancelada.',
};

export const MENSAGENS_LIGACAO: Record<CodigoFalhaLigacao, string> = {
  DOCUMENTO_NAO_ABERTO: 'O documento foi recebido, mas não se conseguiu abri-lo neste computador. Confirme que há um programa para ler PDF.',
  DOCUMENTO_NAO_GUARDADO:
    'O ficheiro foi recebido, mas não se conseguiu gravá-lo na pasta das Transferências deste computador. Confirme que a pasta existe e que há espaço no disco.',
  SEM_LIGACAO: 'Ainda não se indicou o servidor.',
  LIGACAO_INVALIDA:
    'O endereço tem de começar por «https://», sem caminho, e a impressão digital tem 64 algarismos hexadecimais.',
  SERVIDOR_INACESSIVEL:
    'O servidor não responde. Confirme que está ligado, que o endereço está certo e que a rede funciona.',
  CERTIFICADO_INESPERADO:
    'O certificado apresentado não é o desta Instalação. Alguém pode estar a fazer-se passar pelo servidor. Nada foi enviado. Não continue e avise o administrador.',
  RESPOSTA_INVALIDA: 'O servidor deu uma resposta que não se consegue ler. Confirme que o endereço é o do GestPro.',
  PEDIDO_RECUSADO: 'A aplicação recusou fazer este pedido. Contacte o suporte.',
  LIGACAO_NAO_GUARDADA:
    'O certificado foi confirmado, mas não se conseguiu gravar a ligação no disco. A anterior, se havia, continua.',
  SEM_IMPRESSORA: 'Ainda não se escolheu a impressora de talões deste Posto.',
  IMPRESSORA_INVALIDA:
    'Confirme a impressora: o endereço é só um nome ou um IP, a porta vai de 1 a 65535 e a fila tem de ter nome.',
  IMPRESSORA_INACESSIVEL:
    'A impressora não responde ou a fila já não existe. Nada foi enviado. Confirme que está ligada.',
  IMPRESSORA_NAO_GUARDADA: 'Não se conseguiu gravar a escolha no disco. A impressora anterior, se havia, continua.',
  SEM_PAPEL: 'A impressora não tem papel. Nada foi enviado.',
  TAMPA_ABERTA: 'A tampa da impressora está aberta. Nada foi enviado.',
  CONTEUDO_INVALIDO: 'O que se ia imprimir não se consegue ler ou é grande demais. Nada foi enviado. Contacte o suporte.',
  POSTO_NAO_GUARDADO:
    'Não se conseguiu gravar neste computador o segredo que o identifica. Nada foi enviado e nenhum código se gastou. Liberte espaço no disco ou corrija as permissões da pasta da aplicação e repita.',
};

export function codigoDaFalha(erro: unknown): CodigoFalhaLigacao | undefined {
  const codigo = (erro as { codigo?: unknown } | null)?.codigo;
  return !(erro instanceof Recusa) && typeof codigo === 'string' && codigo in MENSAGENS_LIGACAO
    ? (codigo as CodigoFalhaLigacao)
    : undefined;
}

export const REGISTO_ILEGIVEL =
  'O servidor não consegue ler o ficheiro do Registo externo de séries, e sem ele não emite. Não apague o ficheiro: é a prova dos últimos números. Veja se a conta do serviço o pode ler e repita o pedido; se continuar, contacte o suporte.';

export function mensagemDe(erro: unknown): string {
  if (erro instanceof Recusa) {
    if (erro.codigo === 'REGISTO_DE_SERIES_INDISPONIVEL' && erro.detalhes.falha === 'leitura') return REGISTO_ILEGIVEL;
    return erro.codigo && erro.codigo in MENSAGENS_ERRO
      ? MENSAGENS_ERRO[erro.codigo]
      : `O servidor recusou o pedido (estado ${erro.estado}).`;
  }
  const codigo = codigoDaFalha(erro);
  return codigo ? MENSAGENS_LIGACAO[codigo] : 'Ocorreu um erro inesperado na aplicação.';
}
