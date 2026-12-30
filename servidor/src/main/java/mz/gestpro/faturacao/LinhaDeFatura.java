package mz.gestpro.faturacao;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;
import mz.gestpro.contratos.CodigoErro;
import mz.gestpro.contratos.Recusa;

/** Uma linha com as contas feitas e as escalas da base, para duas linhas iguais serem iguais. */
record LinhaDeFatura(UUID produto, String descricao, BigDecimal quantidade, BigDecimal precoUnitario, BigDecimal desconto, BigDecimal taxaIva,
        String motivoIsencao, BigDecimal subtotal, BigDecimal iva, BigDecimal total) {

    /** Arredonda por linha, a 2 casas e meio para cima; o IVA incide sobre o subtotal já arredondado. O documento só soma. */
    static LinhaDeFatura calcular(UUID produto, String descricao, BigDecimal quantidade, BigDecimal precoUnitario, BigDecimal desconto, BigDecimal taxaIva, String motivoIsencao) {
        var isenta = taxaIva.signum() == 0;
        if (isenta && (motivoIsencao == null || motivoIsencao.isBlank())) throw new Recusa(CodigoErro.MOTIVO_ISENCAO_EM_FALTA);
        var base = quantidade.multiply(precoUnitario).subtract(desconto);
        if (base.signum() < 0) throw new Recusa(CodigoErro.DESCONTO_EXCEDE_A_LINHA);
        var subtotal = base.setScale(2, RoundingMode.HALF_UP);
        var iva = subtotal.multiply(taxaIva).setScale(2, RoundingMode.HALF_UP);
        return new LinhaDeFatura(produto, descricao, quantidade.setScale(4), precoUnitario.setScale(2), desconto.setScale(2), taxaIva.setScale(6),
            isenta ? motivoIsencao.strip() : null, subtotal, iva, subtotal.add(iva));
    }
}
