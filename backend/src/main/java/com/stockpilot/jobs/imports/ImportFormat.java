package com.stockpilot.jobs.imports;

import java.math.BigDecimal;
import java.util.List;
import java.util.regex.Pattern;

/** The CSV layout and the per-row rules (the same ones the product API enforces). */
public final class ImportFormat {

    public static final List<String> COLUMNS = List.of("sku", "product", "variant", "brand", "category", "gst_rate", "hsn",
            "mrp", "sell_price", "cost_price", "barcode", "reorder_level", "reorder_qty", "tracks_expiry", "unit");

    private static final Pattern SKU = Pattern.compile("^[A-Za-z0-9._-]{2,40}$");
    private static final Pattern BARCODE = Pattern.compile("^[0-9A-Za-z-]{4,32}$");
    private static final Pattern HSN = Pattern.compile("^[0-9]{4,8}$");
    private static final BigDecimal MAX_GST = BigDecimal.valueOf(40);

    private ImportFormat() {}

    public static ImportRow validate(RawRow r) {
        String sku = r.get("sku");
        if (sku == null || !SKU.matcher(sku).matches()) fail(r, sku, "sku: 2-40 letters, digits, dot, dash or underscore");
        String product = r.get("product"), variant = r.get("variant");
        if (product == null || product.length() > 200) fail(r, sku, "product: required, up to 200 characters");
        if (variant == null || variant.length() > 120) fail(r, sku, "variant: required, up to 120 characters (e.g. Strip of 10)");
        String brand = r.get("brand"), category = r.get("category");
        if (brand != null && brand.length() > 120) fail(r, sku, "brand: up to 120 characters");
        if (category != null && category.length() > 80) fail(r, sku, "category: up to 80 characters");
        BigDecimal gst = decimal(r, sku, "gst_rate", true);
        if (gst.compareTo(MAX_GST) > 0) fail(r, sku, "gst_rate: 0-40");
        String hsn = r.get("hsn");
        if (hsn != null && !HSN.matcher(hsn).matches()) fail(r, sku, "hsn: 4-8 digits");
        BigDecimal mrp = decimal(r, sku, "mrp", true), sell = decimal(r, sku, "sell_price", true);
        BigDecimal cost = decimal(r, sku, "cost_price", true);
        if (sell.compareTo(mrp) > 0) fail(r, sku, "sell_price can't be above mrp");
        String barcode = r.get("barcode");
        if (barcode != null && !BARCODE.matcher(barcode).matches()) fail(r, sku, "barcode: 4-32 letters/digits");
        int reorderLevel = integer(r, sku, "reorder_level"), reorderQty = integer(r, sku, "reorder_qty");
        String te = r.get("tracks_expiry");
        boolean tracks = te != null && (te.equalsIgnoreCase("true") || te.equalsIgnoreCase("yes") || te.equals("1"));
        if (te != null && !tracks && !(te.equalsIgnoreCase("false") || te.equalsIgnoreCase("no") || te.equals("0"))) {
            fail(r, sku, "tracks_expiry: true/false");
        }
        String unit = r.get("unit");
        if (unit != null && unit.length() > 10) fail(r, sku, "unit: up to 10 characters");
        return new ImportRow(r.lineNo(), sku, product, variant, brand, category, gst, hsn, mrp, sell, cost, barcode,
                reorderLevel, reorderQty, tracks, unit == null ? "PCS" : unit.toUpperCase());
    }

    private static BigDecimal decimal(RawRow r, String sku, String col, boolean required) {
        String v = r.get(col);
        if (v == null) {
            if (required) fail(r, sku, col + ": required");
            return null;
        }
        try {
            BigDecimal d = new BigDecimal(v);
            if (d.signum() < 0 || d.scale() > 2 || d.precision() - d.scale() > 10) fail(r, sku, col + ": a positive amount, at most 2 decimals");
            return d;
        } catch (NumberFormatException e) {
            throw new ImportRowException(r.lineNo(), sku, col + ": not a number (" + v + ")");
        }
    }

    private static int integer(RawRow r, String sku, String col) {
        String v = r.get(col);
        if (v == null) return 0;
        try {
            int i = Integer.parseInt(v);
            if (i < 0 || i > 1_000_000) fail(r, sku, col + ": 0-1000000");
            return i;
        } catch (NumberFormatException e) {
            throw new ImportRowException(r.lineNo(), sku, col + ": not a whole number (" + v + ")");
        }
    }

    private static void fail(RawRow r, String sku, String message) {
        throw new ImportRowException(r.lineNo(), sku, message);
    }
}
