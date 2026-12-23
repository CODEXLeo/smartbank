package com.codexleo.smartbank.transfer;

import com.codexleo.smartbank.transfer.dto.TransferResponse;

/** A transfer, and whether it was just made (false) or returned again for a retry (true). */
public record TransferResult(TransferResponse response, boolean replayed) {
}
