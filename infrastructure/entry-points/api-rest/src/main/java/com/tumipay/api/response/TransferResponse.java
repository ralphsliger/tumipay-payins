package com.tumipay.api.response;

import java.util.UUID;

public record TransferResponse(
    UUID transferId,
    String networkCode,
    String txHash,
    int logIndex,
    String assetCode,
    String amount,
    int decimals,
    String fromAddress,
    String toAddress,
    String blockNumber,
    int confirmations,
    boolean reorged,
    String occurredAt,
    String recordedAt) {}
