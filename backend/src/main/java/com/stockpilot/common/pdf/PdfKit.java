package com.stockpilot.common.pdf;

import java.awt.Color;
import java.math.BigDecimal;
import java.util.List;
import org.openpdf.text.Chunk;
import org.openpdf.text.Element;
import org.openpdf.text.Font;
import org.openpdf.text.FontFactory;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.Rectangle;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;

/** The few OpenPDF building blocks our documents (invoices, POs) share. Helvetica has no ₹: use "Rs.". */
public final class PdfKit {

    public static final Font TITLE = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 14);
    public static final Font BOLD = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 8.5f);
    public static final Font NORMAL = FontFactory.getFont(FontFactory.HELVETICA, 8.5f);
    public static final Font SMALL = FontFactory.getFont(FontFactory.HELVETICA, 7.5f, Color.DARK_GRAY);
    private static final Color RULE = new Color(200, 200, 200);
    private static final Color HEAD = new Color(240, 240, 240);

    private PdfKit() {}

    public static PdfPTable table(float... widths) {
        PdfPTable t = new PdfPTable(widths);
        t.setWidthPercentage(100);
        return t;
    }

    /** A body cell with a light rule underneath; text == null gives an empty, borderless container cell. */
    public static PdfPCell cell(String text, int align, boolean bold) {
        PdfPCell c = text == null ? new PdfPCell() : new PdfPCell(new Phrase(text, bold ? BOLD : NORMAL));
        c.setHorizontalAlignment(align);
        c.setBorder(text == null ? Rectangle.NO_BORDER : Rectangle.BOTTOM);
        c.setBorderColor(RULE);
        c.setPadding(4);
        return c;
    }

    /** Name on the first line, small grey detail under it, aligned with the row's other cells. */
    public static PdfPCell twoLine(String main, String detail) {
        Phrase p = new Phrase(main, NORMAL);
        if (detail != null && !detail.isBlank()) p.add(new Chunk("\n" + detail, SMALL));
        PdfPCell c = new PdfPCell(p);
        c.setBorder(Rectangle.BOTTOM);
        c.setBorderColor(RULE);
        c.setPadding(4);
        return c;
    }

    public static void header(PdfPTable t, List<String> labels, int leftAligned) {
        for (int i = 0; i < labels.size(); i++) {
            PdfPCell hc = cell(labels.get(i), i < leftAligned ? Element.ALIGN_LEFT : Element.ALIGN_RIGHT, true);
            hc.setBackgroundColor(HEAD);
            t.addCell(hc);
        }
        t.setHeaderRows(1);
    }

    public static Paragraph right(String text, Font font) {
        Paragraph p = new Paragraph(text, font);
        p.setAlignment(Element.ALIGN_RIGHT);
        return p;
    }

    public static void total(PdfPTable t, String label, BigDecimal amount, Font font) {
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

    public static String money(BigDecimal v) {
        return String.format("%,.2f", v);
    }

    public static String pct(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString() + "%";
    }
}
