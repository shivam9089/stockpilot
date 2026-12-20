package com.stockpilot.sales;

import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.security.StoreAccessService;
import com.stockpilot.common.time.OrgClock;
import com.stockpilot.org.Organization;
import com.stockpilot.org.OrganizationRepository;
import com.stockpilot.store.Store;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.openpdf.text.Document;
import org.openpdf.text.Element;
import org.openpdf.text.Font;
import org.openpdf.text.FontFactory;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.Rectangle;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfWriter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * GST tax invoice as a PDF (OpenPDF). Everything printed comes from the order's own snapshot
 * (names, HSN, rates, amounts), so reprinting an old invoice gives the same document even after
 * the catalog changed. The built-in Helvetica has no ₹ glyph, hence "Rs.".
 */
@Service
public class InvoicePdf {

    private static final Font TITLE = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 14);
    private static final Font BOLD = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8.5f);
    private static final Font NORMAL = FontFactory.getFont(FontFactory.HELVETICA, 8.5f);
    private static final Font SMALL = FontFactory.getFont(FontFactory.HELVETICA, 7.5f, Color.DARK_GRAY);
    private static final Color RULE = new Color(200, 200, 200);
    private static final Color HEAD = new Color(240, 240, 240);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a");

    private final SalesOrderRepository orders;
    private final OrganizationRepository orgs;
    private final StoreAccessService access;
    private final OrgClock clock;

    public InvoicePdf(SalesOrderRepository orders, OrganizationRepository orgs, StoreAccessService access, OrgClock clock) {
        this.orders = orders;
        this.orgs = orgs;
        this.access = access;
        this.clock = clock;
    }

    public record Rendered(String fileName, byte[] bytes) {}

    @Transactional(readOnly = true)
    public Rendered render(long orderId) {
        SalesOrder o = orders.findWithLines(orderId).orElseThrow(() -> ApiException.notFound("Order"));
        access.require(o.getStore().getId());
        if (o.getInvoiceNo() == null) {
            throw ApiException.conflict("NOT_INVOICED", "This bill hasn't been paid, so it has no invoice yet");
        }
        Store store = o.getStore();
        Organization org = orgs.findById(store.getOrgId()).orElseThrow();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 36, 36, 36, 36);
        PdfWriter.getInstance(doc, out);
        doc.addTitle("Tax invoice " + o.getInvoiceNo());
        doc.open();

        // Header: seller on the left, invoice facts on the right.
        PdfPTable head = table(new float[] {3, 2});
        PdfPCell seller = cell(null, Element.ALIGN_LEFT, false);
        seller.addElement(new Paragraph(org.getName(), TITLE));
        seller.addElement(new Paragraph(store.getName(), BOLD));
        if (store.getAddress() != null) seller.addElement(new Paragraph(store.getAddress(), NORMAL));
        String gstin = store.getGstin() != null ? store.getGstin() : org.getGstin();
        if (gstin != null) seller.addElement(new Paragraph("GSTIN: " + gstin, NORMAL));
        head.addCell(seller);
        PdfPCell facts = cell(null, Element.ALIGN_RIGHT, false);
        Paragraph kind = new Paragraph(o.getStatus() == OrderStatus.CANCELLED ? "TAX INVOICE (CANCELLED)" : "TAX INVOICE", TITLE);
        kind.setAlignment(Element.ALIGN_RIGHT);
        facts.addElement(kind);
        facts.addElement(right("Invoice no: " + o.getInvoiceNo(), BOLD));
        facts.addElement(right("Date: " + DATE.format(o.getPaidAt().atZone(clock.zone())), NORMAL));
        if (o.getPlaceOfSupply() != null) facts.addElement(right("Place of supply: " + o.getPlaceOfSupply(), NORMAL));
        head.addCell(facts);
        doc.add(head);

        if (o.getCustomerName() != null || o.getCustomerPhone() != null || o.getCustomerGstin() != null) {
            StringBuilder c = new StringBuilder("Bill to: ");
            if (o.getCustomerName() != null) c.append(o.getCustomerName()).append("   ");
            if (o.getCustomerPhone() != null) c.append("Ph ").append(o.getCustomerPhone()).append("   ");
            if (o.getCustomerGstin() != null) c.append("GSTIN ").append(o.getCustomerGstin());
            Paragraph p = new Paragraph(c.toString().trim(), NORMAL);
            p.setSpacingBefore(8);
            doc.add(p);
        }

        // Lines
        boolean igst = o.isInterstate();
        PdfPTable lines = table(igst ? new float[] {0.5f, 4, 1.1f, 0.7f, 1.2f, 1.1f, 1.3f, 0.8f, 1.2f, 1.4f}
                : new float[] {0.5f, 4, 1.1f, 0.7f, 1.2f, 1.1f, 1.3f, 0.8f, 1.1f, 1.1f, 1.4f});
        lines.setSpacingBefore(10);
        lines.setHeaderRows(1);
        for (String h : igst ? List.of("#", "Item", "HSN", "Qty", "Rate", "Disc.", "Taxable", "GST%", "IGST", "Amount")
                : List.of("#", "Item", "HSN", "Qty", "Rate", "Disc.", "Taxable", "GST%", "CGST", "SGST", "Amount")) {
            PdfPCell hc = cell(h, h.equals("Item") || h.equals("#") ? Element.ALIGN_LEFT : Element.ALIGN_RIGHT, true);
            hc.setBackgroundColor(HEAD);
            lines.addCell(hc);
        }
        for (SalesOrderLine l : o.getLines()) {
            lines.addCell(cell(String.valueOf(l.getLineNo()), Element.ALIGN_LEFT, false));
            PdfPCell item = cell(null, Element.ALIGN_LEFT, false);
            item.addElement(new Phrase(l.getProductName() + " " + l.getVariantName(), NORMAL));
            String note = "SKU " + l.getSku() + "  MRP " + money(l.getMrp())
                    + (l.getQtyReturned() > 0 ? "  (" + l.getQtyReturned() + " returned)" : "");
            item.addElement(new Phrase("\n" + note, SMALL));
            lines.addCell(item);
            lines.addCell(cell(l.getHsnCode() == null ? "" : l.getHsnCode(), Element.ALIGN_RIGHT, false));
            lines.addCell(cell(String.valueOf(l.getQty()), Element.ALIGN_RIGHT, false));
            lines.addCell(cell(money(l.getUnitPrice()), Element.ALIGN_RIGHT, false));
            lines.addCell(cell(l.getDiscount().signum() == 0 ? "" : money(l.getDiscount()), Element.ALIGN_RIGHT, false));
            lines.addCell(cell(money(l.getTaxableValue()), Element.ALIGN_RIGHT, false));
            lines.addCell(cell(pct(l.getGstRate()), Element.ALIGN_RIGHT, false));
            if (igst) {
                lines.addCell(cell(money(l.getIgst()), Element.ALIGN_RIGHT, false));
            } else {
                lines.addCell(cell(money(l.getCgst()), Element.ALIGN_RIGHT, false));
                lines.addCell(cell(money(l.getSgst()), Element.ALIGN_RIGHT, false));
            }
            lines.addCell(cell(money(l.getLineTotal()), Element.ALIGN_RIGHT, false));
        }
        doc.add(lines);

        // Tax summary by rate (required on GST invoices) next to the bill totals.
        PdfPTable bottom = table(new float[] {3, 2});
        bottom.setSpacingBefore(10);
        PdfPTable taxes = table(igst ? new float[] {1, 1.4f, 1.4f} : new float[] {1, 1.4f, 1.2f, 1.2f});
        for (String h : igst ? List.of("GST%", "Taxable", "IGST") : List.of("GST%", "Taxable", "CGST", "SGST")) {
            PdfPCell hc = cell(h, Element.ALIGN_RIGHT, true);
            hc.setBackgroundColor(HEAD);
            taxes.addCell(hc);
        }
        Map<BigDecimal, BigDecimal[]> byRate = new TreeMap<>();
        for (SalesOrderLine l : o.getLines()) {
            BigDecimal[] t = byRate.computeIfAbsent(l.getGstRate().stripTrailingZeros(),
                    r -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            t[0] = t[0].add(l.getTaxableValue());
            t[1] = t[1].add(l.getCgst());
            t[2] = t[2].add(l.getSgst());
            t[3] = t[3].add(l.getIgst());
        }
        byRate.forEach((rate, t) -> {
            taxes.addCell(cell(pct(rate), Element.ALIGN_RIGHT, false));
            taxes.addCell(cell(money(t[0]), Element.ALIGN_RIGHT, false));
            if (igst) {
                taxes.addCell(cell(money(t[3]), Element.ALIGN_RIGHT, false));
            } else {
                taxes.addCell(cell(money(t[1]), Element.ALIGN_RIGHT, false));
                taxes.addCell(cell(money(t[2]), Element.ALIGN_RIGHT, false));
            }
        });
        PdfPCell left = cell(null, Element.ALIGN_LEFT, false);
        left.addElement(taxes);
        left.setPaddingRight(16);
        bottom.addCell(left);

        PdfPTable totals = table(new float[] {2, 1.3f});
        total(totals, "Taxable value", o.getSubtotal(), NORMAL);
        if (igst) total(totals, "IGST", o.getIgstTotal(), NORMAL);
        else {
            total(totals, "CGST", o.getCgstTotal(), NORMAL);
            total(totals, "SGST", o.getSgstTotal(), NORMAL);
        }
        if (o.getDiscountTotal().signum() > 0) total(totals, "Discount (included above)", o.getDiscountTotal(), NORMAL);
        total(totals, "Round off", o.getRoundOff(), NORMAL);
        total(totals, "Total (Rs.)", o.getGrandTotal(), BOLD);
        for (Payment p : o.getPayments()) {
            total(totals, (p.getKind() == Payment.Kind.REFUND ? "Refund " : "Paid ") + p.getMethod(),
                    p.getKind() == Payment.Kind.REFUND ? p.getAmount().negate() : p.getAmount(), NORMAL);
        }
        if (o.getChangeDue().signum() > 0) total(totals, "Change given", o.getChangeDue(), NORMAL);
        PdfPCell rightCell = cell(null, Element.ALIGN_RIGHT, false);
        rightCell.addElement(totals);
        bottom.addCell(rightCell);
        doc.add(bottom);

        Paragraph foot = new Paragraph("Prices include GST. Thank you for shopping with us.", SMALL);
        foot.setSpacingBefore(16);
        foot.setAlignment(Element.ALIGN_CENTER);
        doc.add(foot);
        doc.close();
        return new Rendered("invoice-" + o.getInvoiceNo().replace('/', '-') + ".pdf", out.toByteArray());
    }

    private static PdfPTable table(float[] widths) {
        PdfPTable t = new PdfPTable(widths);
        t.setWidthPercentage(100);
        return t;
    }

    private static PdfPCell cell(String text, int align, boolean bold) {
        PdfPCell c = text == null ? new PdfPCell() : new PdfPCell(new Phrase(text, bold ? BOLD : NORMAL));
        c.setHorizontalAlignment(align);
        c.setBorder(text == null ? Rectangle.NO_BORDER : Rectangle.BOTTOM);
        c.setBorderColor(RULE);
        c.setPadding(4);
        return c;
    }

    private static Paragraph right(String text, Font font) {
        Paragraph p = new Paragraph(text, font);
        p.setAlignment(Element.ALIGN_RIGHT);
        return p;
    }

    private static void total(PdfPTable t, String label, BigDecimal amount, Font font) {
        PdfPCell l = new PdfPCell(new Phrase(label, font));
        PdfPCell v = new PdfPCell(new Phrase(money(amount), font));
        for (PdfPCell c : List.of(l, v)) {
            c.setBorder(Rectangle.NO_BORDER);
            c.setPadding(3);
        }
        v.setHorizontalAlignment(Element.ALIGN_RIGHT);
        t.addCell(l);
        t.addCell(v);
    }

    private static String money(BigDecimal v) {
        return String.format("%,.2f", v);
    }

    private static String pct(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString() + "%";
    }
}
