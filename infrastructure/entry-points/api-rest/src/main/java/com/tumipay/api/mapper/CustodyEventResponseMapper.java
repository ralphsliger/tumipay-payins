package com.tumipay.api.mapper;

import com.tumipay.api.response.CustodyEventReceiptResponse;
import com.tumipay.api.response.Envelope;
import com.tumipay.model.custodyevent.CustodyReceipt;

public final class CustodyEventResponseMapper {

  private CustodyEventResponseMapper() {}

  public static Envelope<CustodyEventReceiptResponse> receipt(CustodyReceipt receipt) {
    return Envelope.success(
        new CustodyEventReceiptResponse(
            receipt.receiptId().toString(), receipt.eventId(), receipt.acceptedAt().toString()));
  }
}
