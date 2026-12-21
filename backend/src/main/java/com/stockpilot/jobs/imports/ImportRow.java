package com.stockpilot.jobs.imports;

import java.math.BigDecimal;

/** One validated CSV row = one variant (pack size) of a product. */
public record ImportRow(int lineNo, String sku, String product, String variant, String brand, String category,
        BigDecimal gstRate, String hsn, BigDecimal mrp, BigDecimal sellPrice, BigDecimal costPrice, String barcode,
        int reorderLevel, int reorderQty, boolean tracksExpiry, String unit) {}
