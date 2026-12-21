package com.stockpilot.jobs.imports;

import java.util.Map;

/** A CSV line as text, with its line number for the error report. */
public record RawRow(int lineNo, Map<String, String> fields) {

    public String get(String column) {
        String v = fields.get(column);
        return v == null || v.isBlank() ? null : v.trim();
    }
}
