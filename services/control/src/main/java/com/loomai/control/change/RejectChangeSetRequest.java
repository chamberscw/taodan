package com.loomai.control.change;

import jakarta.validation.constraints.Size;

/**
 * Request body for rejecting (abandoning) an open / in_review ChangeSet.
 * {@code reason} is optional and recorded in the audit detail.
 */
public record RejectChangeSetRequest(@Size(max = 2000) String reason) {}
