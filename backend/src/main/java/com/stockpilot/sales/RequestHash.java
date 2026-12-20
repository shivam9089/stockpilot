package com.stockpilot.sales;

import com.stockpilot.common.security.TokenHasher;
import com.stockpilot.sales.SalesDtos.CheckoutRequest;
import com.stockpilot.sales.SalesDtos.CustomerRequest;
import java.math.BigDecimal;

/**
 * Fingerprint of a checkout request, stored with its Idempotency-Key. A retry with the same key
 * must carry the same sale; numbers are normalised so "90" and "90.00" count as the same body.
 */
final class RequestHash {

    private RequestHash() {}

    static String of(long storeId, CheckoutRequest req) {
        StringBuilder sb = new StringBuilder("checkout|").append(storeId);
        CustomerRequest c = req.customer();
        sb.append("|c:").append(c == null ? "" : str(c.name()) + "," + str(c.phone()) + "," + str(c.gstin()));
        req.lines().forEach(l -> sb.append("|l:").append(l.variantId()).append(',').append(l.qty()).append(',')
                .append(num(l.discount())));
        req.payments().forEach(p -> sb.append("|p:").append(p.method()).append(',').append(num(p.amount())).append(',')
                .append(str(p.reference())));
        return TokenHasher.hash(sb.toString());
    }

    private static String str(String s) {
        return s == null ? "" : s.trim().replace("|", "\\|").replace(",", "\\,");
    }

    private static String num(BigDecimal n) {
        return n == null || n.signum() == 0 ? "0" : n.stripTrailingZeros().toPlainString();
    }
}
