package com.stockpilot.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.stockpilot.common.persistence.DocumentNumbers;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class GstTests {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Test
    void intraStateSplitsTaxIntoEqualHalvesThatAddUpExactly() {
        Gst.LineTax t = Gst.line(new Gst.LineInput(d("90.00"), 3, null, d("12")), false);
        assertThat(t.lineTotal()).isEqualByComparingTo("270.00");
        assertThat(t.cgst()).isEqualByComparingTo("14.46");
        assertThat(t.sgst()).isEqualByComparingTo("14.46");
        assertThat(t.igst()).isEqualByComparingTo("0");
        assertThat(t.taxable()).isEqualByComparingTo("241.08");
        assertThat(t.taxable().add(t.tax())).isEqualByComparingTo(t.lineTotal());
    }

    @Test
    void interStateChargesIgst() {
        Gst.LineTax t = Gst.line(new Gst.LineInput(d("90.00"), 3, null, d("12")), true);
        assertThat(t.igst()).isEqualByComparingTo("28.93");
        assertThat(t.cgst().add(t.sgst())).isEqualByComparingTo("0");
        assertThat(t.taxable()).isEqualByComparingTo("241.07");
    }

    @Test
    void discountComesOffBeforeTaxAndBillRoundsToTheRupee() {
        Gst.LineTax a = Gst.line(new Gst.LineInput(d("90.00"), 3, d("5.50"), d("12")), false);
        Gst.LineTax b = Gst.line(new Gst.LineInput(d("10.00"), 1, null, d("0")), false);
        assertThat(a.lineTotal()).isEqualByComparingTo("264.50");
        assertThat(b.taxable()).isEqualByComparingTo("10.00");
        Gst.Totals t = Gst.totals(List.of(a, b));
        assertThat(t.itemsTotal()).isEqualByComparingTo("274.50");
        assertThat(t.grandTotal()).isEqualByComparingTo("275.00");
        assertThat(t.roundOff()).isEqualByComparingTo("0.50");
        assertThat(t.discountTotal()).isEqualByComparingTo("5.50");
        assertThat(t.subtotal().add(t.taxTotal())).isEqualByComparingTo(t.itemsTotal());
    }

    @Test
    void discountCantExceedTheLine() {
        assertThatThrownBy(() -> Gst.line(new Gst.LineInput(d("10"), 1, d("10.01"), d("5")), false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refundsAreProRataAndTheLastOneTakesTheRemainder() {
        BigDecimal total = d("100.00"); // 3 units
        BigDecimal first = Gst.refund(total, 3, 0, BigDecimal.ZERO, 1);
        BigDecimal second = Gst.refund(total, 3, 1, first, 1);
        BigDecimal last = Gst.refund(total, 3, 2, first.add(second), 1);
        assertThat(first).isEqualByComparingTo("33.33");
        assertThat(second).isEqualByComparingTo("33.33");
        assertThat(last).isEqualByComparingTo("33.34");
        assertThat(first.add(second).add(last)).isEqualByComparingTo(total);
    }

    @Test
    void financialYearRunsAprilToMarch() {
        assertThat(DocumentNumbers.financialYear(LocalDate.of(2026, 12, 20))).isEqualTo("2627");
        assertThat(DocumentNumbers.financialYear(LocalDate.of(2027, 3, 31))).isEqualTo("2627");
        assertThat(DocumentNumbers.financialYear(LocalDate.of(2027, 4, 1))).isEqualTo("2728");
        assertThat(DocumentNumbers.financialYear(LocalDate.of(2099, 6, 1))).isEqualTo("9900");
    }

    @Test
    void statusMachine() {
        assertThat(OrderStatus.DRAFT.canMoveTo(OrderStatus.PAID)).isTrue();
        assertThat(OrderStatus.CANCELLED.canMoveTo(OrderStatus.PAID)).isFalse();
        assertThat(OrderStatus.PAID.canMoveTo(OrderStatus.RESERVED)).isFalse();
        assertThat(OrderStatus.PARTIALLY_RETURNED.canMoveTo(OrderStatus.CANCELLED)).isFalse();
        assertThat(OrderStatus.RETURNED.canMoveTo(OrderStatus.RETURNED)).isFalse();
    }
}
