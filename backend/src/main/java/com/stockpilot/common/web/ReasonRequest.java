package com.stockpilot.common.web;

import jakarta.validation.constraints.Size;

/** Optional free-text reason for cancelling, rejecting or closing a document. */
public record ReasonRequest(@Size(max = 200) String reason) {}
