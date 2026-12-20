package com.stockpilot.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * GST arithmetic for tax-inclusive (MRP-style) prices. Pure functions, unit tested on their own.
 *
 * <ul>
 *   <li>line total = unit price × qty − discount (what the customer pays for the line);</li>
 *   <li>tax is carved out of the line total: tax = total × rate / (100 + rate);</li>
 *   <li>intra-state supply splits it into equal CGST and SGST halves (each rounded to the paisa, so
 *       taxable + CGST + SGST is exactly the line total); inter-state supply charges IGST instead;</li>
 *   <li>the bill is rounded to the nearest rupee and the difference shown as round-off.</li>
 * </ul>
 */
public final class Gst {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** 0.00: money always carries two decimals, in memory as in the database. */
    public static final BigDecimal ZERO = new BigDecimal("0.00");

    private Gst() {}

    public record LineInput(BigDecimal unitPrice, int qty, BigDecimal discount, BigDecimal gstRate) {}

    public record LineTax(BigDecimal lineTotal, BigDecimal discount, BigDecimal taxable, BigDecimal cgst,
            BigDecimal sgst, BigDecimal igst) {
        public BigDecimal tax() {
            return cgst.add(sgst).add(igst);
        }
    }

    public record Totals(BigDecimal subtotal, BigDecimal discountTotal, BigDecimal cgst, BigDecimal sgst,
            BigDecimal igst, BigDecimal taxTotal, BigDecimal itemsTotal, BigDecimal roundOff, BigDecimal grandTotal) {}

    public static LineTax line(LineInput in, boolean interstate) {
        BigDecimal gross = money(in.unitPrice().multiply(BigDecimal.valueOf(in.qty())));
        BigDecimal discount = money(in.discount() == null ? BigDecimal.ZERO : in.discount());
        if (discount.signum() < 0 || discount.compareTo(gross) > 0) {
            throw new IllegalArgumentException("discount must be between 0 and " + gross);
        }
        BigDecimal total = gross.subtract(discount);
        BigDecimal rate = in.gstRate();
        BigDecimal zero = money(BigDecimal.ZERO);
        if (rate.signum() == 0) return new LineTax(total, discount, total, zero, zero, zero);
        BigDecimal taxShare = total.multiply(rate);
        if (interstate) {
            BigDecimal igst = taxShare.divide(HUNDRED.add(rate), 2, RoundingMode.HALF_UP);
            return new LineTax(total, discount, total.subtract(igst), zero, zero, igst);
        }
        BigDecimal half = taxShare.divide(HUNDRED.add(rate).multiply(BigDecimal.TWO), 2, RoundingMode.HALF_UP);
        return new LineTax(total, discount, total.subtract(half).subtract(half), half, half, zero);
    }

    public static Totals totals(List<LineTax> lines) {
        BigDecimal subtotal = sum(lines, LineTax::taxable), discount = sum(lines, LineTax::discount);
        BigDecimal cgst = sum(lines, LineTax::cgst), sgst = sum(lines, LineTax::sgst), igst = sum(lines, LineTax::igst);
        BigDecimal items = sum(lines, LineTax::lineTotal);
        BigDecimal grand = items.setScale(0, RoundingMode.HALF_UP).setScale(2);
        return new Totals(subtotal, discount, cgst, sgst, igst, cgst.add(sgst).add(igst), items, grand.subtract(items), grand);
    }

    /**
     * Refund for returning {@code qty} more units of a line. Pro rata, except that the return that
     * brings the line to fully returned gets exactly what is left, so rounding never leaks paise.
     */
    public static BigDecimal refund(BigDecimal lineTotal, int lineQty, int alreadyReturned, BigDecimal alreadyRefunded,
            int qty) {
        if (alreadyReturned + qty == lineQty) return lineTotal.subtract(alreadyRefunded);
        return lineTotal.multiply(BigDecimal.valueOf(qty)).divide(BigDecimal.valueOf(lineQty), 2, RoundingMode.HALF_UP);
    }

    /** The first two digits of a GSTIN are the state code ("29" = Karnataka). */
    public static String stateOf(String gstin) {
        return gstin == null || gstin.length() < 2 ? null : gstin.substring(0, 2);
    }

    public static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal sum(List<LineTax> lines, java.util.function.Function<LineTax, BigDecimal> f) {
        return lines.stream().map(f).reduce(money(BigDecimal.ZERO), BigDecimal::add);
    }
}
