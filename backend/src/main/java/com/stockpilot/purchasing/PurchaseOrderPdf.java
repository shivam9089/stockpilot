package com.stockpilot.purchasing;

import static com.stockpilot.common.pdf.PdfKit.BOLD;
import static com.stockpilot.common.pdf.PdfKit.NORMAL;
import static com.stockpilot.common.pdf.PdfKit.SMALL;
import static com.stockpilot.common.pdf.PdfKit.TITLE;

import com.stockpilot.catalog.Supplier;
import com.stockpilot.common.pdf.PdfKit;
import com.stockpilot.org.Organization;
import com.stockpilot.org.OrganizationRepository;
import com.stockpilot.store.Store;
import java.io.ByteArrayOutputStream;
import java.util.List;
import org.openpdf.text.Document;
import org.openpdf.text.Element;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfWriter;
import org.springframework.stereotype.Component;

/** The purchase order as sent to the supplier. Call inside a transaction (lines load lazily). */
@Component
public class PurchaseOrderPdf {

    public record Rendered(String fileName, byte[] bytes) {}

    private final OrganizationRepository orgs;

    public PurchaseOrderPdf(OrganizationRepository orgs) {
        this.orgs = orgs;
    }

    public Rendered render(PurchaseOrder po) {
        Store store = po.getStore();
        Supplier s = po.getSupplier();
        Organization org = orgs.findById(store.getOrgId()).orElseThrow();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Document doc = new Document(PageSize.A4, 36, 36, 36, 36);
        PdfWriter.getInstance(doc, out);
        doc.addTitle("Purchase order " + po.getNumber());
        doc.open();

        PdfPTable head = PdfKit.table(3, 2);
        PdfPCell buyer = PdfKit.cell(null, Element.ALIGN_LEFT, false);
        buyer.addElement(new Paragraph(org.getName(), TITLE));
        buyer.addElement(new Paragraph("Deliver to: " + store.getName(), BOLD));
        if (store.getAddress() != null) buyer.addElement(new Paragraph(store.getAddress(), NORMAL));
        String gstin = store.getGstin() != null ? store.getGstin() : org.getGstin();
        if (gstin != null) buyer.addElement(new Paragraph("GSTIN: " + gstin, NORMAL));
        head.addCell(buyer);
        PdfPCell facts = PdfKit.cell(null, Element.ALIGN_RIGHT, false);
        facts.addElement(PdfKit.right("PURCHASE ORDER", TITLE));
        facts.addElement(PdfKit.right("No: " + po.getNumber(), BOLD));
        if (po.getExpectedDate() != null) facts.addElement(PdfKit.right("Needed by: " + po.getExpectedDate(), NORMAL));
        head.addCell(facts);
        doc.add(head);

        Paragraph to = new Paragraph("Supplier: " + s.getName()
                + (s.getGstin() != null ? "   GSTIN " + s.getGstin() : "")
                + (s.getPhone() != null ? "   Ph " + s.getPhone() : ""), NORMAL);
        to.setSpacingBefore(8);
        doc.add(to);

        PdfPTable lines = PdfKit.table(0.5f, 5, 1.2f, 1.4f, 1.6f);
        lines.setSpacingBefore(10);
        PdfKit.header(lines, List.of("#", "Item", "Qty", "Unit cost", "Amount"), 2);
        for (PurchaseOrderLine l : po.getLines()) {
            lines.addCell(PdfKit.cell(String.valueOf(l.getLineNo()), Element.ALIGN_LEFT, false));
            lines.addCell(PdfKit.twoLine(l.getProductName() + " " + l.getVariantName(), "SKU " + l.getSku()));
            lines.addCell(PdfKit.cell(String.valueOf(l.getQtyOrdered()), Element.ALIGN_RIGHT, false));
            lines.addCell(PdfKit.cell(PdfKit.money(l.getUnitCost()), Element.ALIGN_RIGHT, false));
            lines.addCell(PdfKit.cell(PdfKit.money(l.getLineTotal()), Element.ALIGN_RIGHT, false));
        }
        doc.add(lines);

        PdfPTable totals = PdfKit.table(4, 1.6f);
        totals.setSpacingBefore(6);
        PdfKit.total(totals, "Total (Rs., before tax)", po.getTotalCost(), BOLD);
        doc.add(totals);
        if (po.getNote() != null) {
            Paragraph note = new Paragraph("Note: " + po.getNote(), NORMAL);
            note.setSpacingBefore(10);
            doc.add(note);
        }
        Paragraph foot = new Paragraph("Please quote " + po.getNumber() + " on your invoice and delivery note, "
                + "with batch numbers and expiry dates for medicines.", SMALL);
        foot.setSpacingBefore(16);
        doc.add(foot);
        doc.close();
        return new Rendered("po-" + po.getNumber().replace('/', '-') + ".pdf", out.toByteArray());
    }
}
