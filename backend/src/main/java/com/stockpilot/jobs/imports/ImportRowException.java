package com.stockpilot.jobs.imports;

/** A row that can't be imported. The step skips it and records why; the rest of the file goes on. */
public class ImportRowException extends RuntimeException {

    private final int lineNo;
    private final String sku;

    public ImportRowException(int lineNo, String sku, String message) {
        super(message);
        this.lineNo = lineNo;
        this.sku = sku;
    }

    public int getLineNo() { return lineNo; }
    public String getSku() { return sku; }
}
