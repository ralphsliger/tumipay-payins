package com.tumipay.api.controller;

import com.tumipay.api.exception.ProviderEventConflict;
import com.tumipay.api.mapper.CustodyEventRequestMapper;
import com.tumipay.api.request.CustodyEventRequest;
import com.tumipay.api.response.CustodyEventReceiptResponse;
import com.tumipay.api.response.Envelope;
import com.tumipay.api.security.CustodySignatureAdvice;
import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.CustodyReceipt;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.usecase.ingestcustodyevent.IngestCustodyEventUseCase;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/custody/events")
@RequiredArgsConstructor
public final class CustodyEventController {

  private static final Logger LOGGER = LoggerFactory.getLogger(CustodyEventController.class);

  private final IngestCustodyEventUseCase ingestCustodyEventUseCase;

  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<Envelope<CustodyEventReceiptResponse>> ingest(
      @Valid @RequestBody CustodyEventRequest request,
      @RequestAttribute(CustodySignatureAdvice.SIGNED_BODY) byte[] signedBody) {
    CustodyEvent event = CustodyEventRequestMapper.toEvent(request);
    CustodyReceipt receipt = ingestCustodyEventUseCase.ingest(event, signedBody);
    logReceipt(receipt, event.identity());
    if (receipt.outcome() == CustodyReceipt.Outcome.CONFLICT) {
      throw new ProviderEventConflict();
    }
    return ResponseEntity.status(HttpStatus.ACCEPTED)
        .body(
            Envelope.success(
                new CustodyEventReceiptResponse(
                    receipt.receiptId().toString(),
                    receipt.eventId(),
                    receipt.acceptedAt().toString())));
  }

  private static void logReceipt(CustodyReceipt receipt, TransferIdentity transfer) {
    LOGGER
        .atInfo()
        .addKeyValue("receipt_id", receipt.receiptId())
        .addKeyValue("network_code", transfer.networkCode())
        .addKeyValue("tx_hash", transfer.transactionHash())
        .addKeyValue("log_index", transfer.logIndex())
        .addKeyValue("outcome", receipt.outcome())
        .log("Custody event received");
  }
}
