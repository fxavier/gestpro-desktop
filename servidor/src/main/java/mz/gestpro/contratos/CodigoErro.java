package mz.gestpro.contratos;

/** Códigos estáveis do contrato api-v1. O cliente decide pelo código, nunca pela mensagem. */
public enum CodigoErro {
    PEDIDO_INVALIDO(400, "O pedido tem dados em falta ou inválidos."),
    NAO_ENCONTRADO(404, "Não foi encontrado."),
    ERRO_INTERNO(500, "Ocorreu um erro no servidor."),
    BASE_DADOS_INDISPONIVEL(503, "A base de dados não está disponível."),
    SESSAO_INVALIDA(401, "A sessão terminou. Entre novamente."),
    CREDENCIAIS_INVALIDAS(401, "Nome de utilizador ou palavra-passe errados."),
    CONTA_BLOQUEADA(423, "Conta bloqueada por tentativas falhadas. Tente mais tarde."),
    CODIGO_ARRANQUE_INVALIDO(403, "O código de arranque não está certo."),
    ARRANQUE_JA_FEITO(409, "Esta Instalação já tem administrador."),
    CODIGO_RECUPERACAO_INVALIDO(403, "O Código de recuperação não está certo."),
    SEM_PERMISSAO(403, "Não tem permissão para esta operação."),
    NOME_UTILIZADOR_EM_USO(409, "Já existe um utilizador com esse nome."),
    ULTIMO_ADMINISTRADOR(409, "A Instalação tem de manter um administrador activo."),
    LIMITE_DE_UTILIZADORES(409, "A Licença não permite mais utilizadores activos."),
    INSTALACAO_EM_LEITURA(403, "A Instalação está em Leitura: só pode consultar e exportar."),
    RELOGIO_RECUADO(409, "O relógio do servidor está atrasado. Acerte-o para voltar a emitir."),
    MODULO_DESLIGADO(403, "Este módulo está desligado."),
    MODULO_INDISPONIVEL(403, "Este módulo não está incluído na Licença."),
    MODULO_EM_LEITURA(403, "Este módulo está em Leitura: só pode consultar e exportar."),
    MODULO_COM_DEPENDENTES(409, "Há módulos ligados que precisam deste."),
    MODULO_SEM_DIREITO(409, "A Licença não inclui este módulo."),
    MODULO_DEPENDENCIA_INACTIVA(409, "Falta activar um módulo de que este depende."),
    NUCLEO_NAO_SE_DESLIGA(409, "O Núcleo está sempre activo."),
    LICENCA_ILEGIVEL(422, "O ficheiro não é legível ou está incompleto."),
    CHAVE_DESCONHECIDA(422, "O ficheiro não foi emitido para este produto."),
    ASSINATURA_INVALIDA(422, "O ficheiro foi alterado ou não é autêntico."),
    VERSAO_NAO_SUPORTADA(422, "O ficheiro exige uma versão mais recente do GestPro."),
    SEM_VALIDADE(422, "A Licença não tem data de fim."),
    OUTRA_INSTALACAO(422, "O ficheiro pertence a outra Instalação."),
    REVISAO_INFERIOR(409, "Já foi aplicada uma Revisão mais recente."),
    REVISAO_EM_CONFLITO(409, "Já foi aplicada outra Licença com a mesma Revisão."),
    DESBLOQUEIO_JA_USADO(409, "Este ficheiro de desbloqueio já foi usado."),
    EMPRESA_POR_PREENCHER(409, "Faltam os dados da empresa. O administrador tem de os preencher antes de emitir."),
    NUIT_EM_USO(409, "Já existe um cliente com esse NUIT."),
    SKU_EM_USO(409, "Já existe um produto com esse código."),
    CLIENTE_NAO_ATIVO(409, "O cliente está desactivado e não pode receber facturas a crédito."),
    TAXA_IVA_SEM_VIGENCIA(422, "A taxa de IVA não está em vigor nessa data."),
    MOTIVO_ISENCAO_EM_FALTA(422, "Uma linha com IVA a 0% tem de indicar o motivo de isenção ou de não sujeição."),
    DESCONTO_EXCEDE_A_LINHA(422, "O desconto não pode exceder o valor da linha."),
    VENCIMENTO_ANTERIOR_A_EMISSAO(422, "A data de vencimento não pode ser anterior à de emissão."),
    SERIE_NAO_ENCONTRADA(409, "Não há série de documentos para o ano dessa data."),
    DATA_ANTERIOR_AO_ULTIMO_DOCUMENTO_DA_SERIE(409, "A data é anterior à do último documento da série."),
    PDF_POR_GERAR(503, "O documento foi emitido, mas o PDF ainda não pôde ser gerado. Tente de novo."),
    VALOR_DEMASIADO_GRANDE(422, "O valor é demasiado grande."),
    FATURA_JA_EMITIDA(409, "Esta factura já foi emitida com outros dados. Consulte-a antes de emitir de novo."),
    PDF_ALTERADO(409, "O PDF guardado falta ou foi alterado. Reponha-o a partir de uma cópia de segurança."),
    FATURA_ALTERADA(409, "A fatura foi alterada na base de dados depois de emitida. Reponha-a a partir de uma cópia de segurança."),
    SERIE_INCOMPLETA(409, "A série de facturas foi alterada na base de dados. Reponha-a a partir de uma cópia de segurança."),
    // Fase 2: cadastros, inventário e caixa.
    CATEGORIA_EM_USO(409, "Já existe uma categoria com esse nome."),
    CODIGO_BARRAS_EM_USO(409, "Já existe um produto com esse código de barras."),
    CONTA_VENDAS_INVALIDA(422, "A conta tem de ser de vendas (71) e aceitar lançamentos."),
    ARMAZEM_EM_USO(409, "Já existe um armazém com esse código."),
    ARMAZEM_INACTIVO(409, "O armazém está desactivado."),
    LIMITE_DE_ARMAZENS(409, "A Licença não permite mais armazéns activos."),
    PRODUTO_SEM_STOCK(422, "Este produto não controla stock."),
    STOCK_INSUFICIENTE(409, "Não há stock suficiente."),
    MOVIMENTO_JA_REGISTADO(409, "Este movimento já foi registado com outros dados."),
    CONTAGEM_EM_ABERTO(409, "Já há uma contagem aberta neste armazém."),
    CONTAGEM_NAO_ABERTA(409, "A contagem já não está aberta."),
    CONTAGEM_POR_RECONCILIAR(409, "A contagem ainda não foi reconciliada."),
    ITEM_POR_CONTAR(409, "Conte o produto antes de justificar a diferença."),
    ITENS_PENDENTES(409, "Ainda há produtos por contar."),
    DISCREPANCIA_SEM_APROVACAO(403, "Há diferenças acima do limite. Precisam da aprovação de um responsável."),
    TERMINAL_EM_USO(409, "Já existe um Terminal POS com esse código."),
    TERMINAL_INACTIVO(409, "O Terminal POS está desactivado."),
    TERMINAL_COM_CAIXA_ABERTO(409, "Este Terminal POS já tem o caixa aberto."),
    SESSAO_CAIXA_FECHADA(409, "O caixa já não está aberto."),
    SESSAO_CAIXA_DE_OUTRO(403, "Só o responsável pelo caixa, ou quem tenha essa permissão, o pode fechar."),
    CAIXA_COM_MOVIMENTOS(409, "O caixa já tem movimentos: não se cancela, fecha-se."),
    SALDO_DE_CAIXA_INSUFICIENTE(409, "O caixa não tem esse dinheiro."),
    OPERACAO_JA_REGISTADA(409, "Esta operação já foi registada com outros dados."),
    PAGAMENTO_EXCEDE_SALDO(409, "O valor é maior do que o que está em aberto."),
    PAGAMENTO_ANTERIOR_A_EMISSAO(422, "A data do pagamento não pode ser anterior à do documento."),
    MEIO_PAGAMENTO_SEM_PERMISSAO(403, "Não tem permissão para este meio de pagamento."),
    CONTA_BANCARIA_INVALIDA(422, "Escolha uma conta bancária activa e adequada ao meio de pagamento."),
    RECEBIMENTO_JA_ANULADO(409, "Este recebimento já foi anulado."),
    NC_EXCEDE_FATURA(409, "A nota de crédito passa do que ainda se pode creditar nesta factura."),
    NOTA_ANTERIOR_A_FATURA(422, "A nota não pode ter data anterior à da factura."),
    DEVOLUCAO_SEM_MEIO(422, "Há dinheiro a devolver: indique como."),
    NOTA_JA_TERMINADA(409, "Esta nota já foi liquidada ou cancelada."),
    CONTA_CREDITO_INVALIDA(422, "Indique uma conta adequada à natureza da nota de débito."),
    FATURA_DE_OUTRO_CLIENTE(422, "A factura é de outro cliente."),
    CLIENTE_COM_DIVIDA(409, "O cliente tem documentos por pagar e não pode ser desactivado."),
    CLIENTE_TECNICO(409, "O Consumidor Final não se altera nem recebe crédito."),
    FORNECEDOR_EM_USO(409, "Já existe um fornecedor com esse código ou NUIT."),
    CONTA_BANCARIA_EM_USO(409, "Já existe uma conta bancária com esse nome."),
    IMPORTACAO_REPETIDA(409, "Este ficheiro já foi importado."),
    FICHEIRO_ILEGIVEL(422, "O ficheiro não é um .csv ou .xlsx legível, ou é grande demais."),
    TERMINAL_SEM_CAIXA(409, "Este Terminal POS não tem o caixa aberto."),
    TERMINAL_SEM_ARMAZEM(409, "Falta dizer de que armazém vende este Terminal POS."),
    SESSAO_POS_FECHADA(409, "A sessão POS já não está aberta."),
    SESSAO_POS_DE_OUTRO(403, "A sessão POS é de outro operador."),
    PAGAMENTOS_NAO_BATEM_TOTAL(422, "Os pagamentos não somam o total."),
    CLIENTE_OBRIGATORIO(422, "Uma venda a crédito precisa de cliente."),
    PRODUTO_INACTIVO(409, "O produto está desactivado."),
    VENDA_JA_ANULADA(409, "Esta venda já foi anulada.");

    private final int estadoHttp;
    private final String mensagem;

    CodigoErro(int estadoHttp, String mensagem) {
        this.estadoHttp = estadoHttp;
        this.mensagem = mensagem;
    }

    public int estadoHttp() {
        return estadoHttp;
    }

    public String mensagem() {
        return mensagem;
    }
}
