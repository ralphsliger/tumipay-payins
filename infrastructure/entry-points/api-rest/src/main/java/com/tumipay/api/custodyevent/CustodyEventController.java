package com.tumipay.api.custodyevent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.tumipay.api.shared.Envelope;
import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.CustodyReceipt;
import com.tumipay.model.custodyevent.ReceivedCustodyEvent;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.usecase.ingestcustodyevent.IngestCustodyEventUseCase;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.io.IOException;
import java.io.InputStream;
import java.util.Comparator;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/custody/events")
public final class CustodyEventController {

  private static final Logger LOGGER = LoggerFactory.getLogger(CustodyEventController.class);
  private static final PropertyNamingStrategies.SnakeCaseStrategy SNAKE_CASE =
      new PropertyNamingStrategies.SnakeCaseStrategy();

  private final IngestCustodyEventUseCase ingestion;
  private final CustodySignatureVerifier signatures;
  private final ObjectMapper json;
  private final Validator validator;

  public CustodyEventController(
      IngestCustodyEventUseCase ingestion,
      CustodySignatureVerifier signatures,
      ObjectMapper json,
      Validator validator) {
    this.ingestion = ingestion;
    this.signatures = signatures;
    this.json = json;
    this.validator = validator;
  }

  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<Envelope<Receipt>> ingest(
      @RequestHeader(name = "X-Custody-Signature", required = false) String signature,
      @RequestHeader(name = "Content-Encoding", required = false) String encoding,
      HttpServletRequest request)
      throws IOException, HttpMediaTypeNotSupportedException {
    if (encoding != null && !"identity".equalsIgnoreCase(encoding.strip())) {
      throw new HttpMediaTypeNotSupportedException("Only identity content encoding is accepted");
    }
    byte[] body = boundedBody(request);
    signatures.verify(body, signature);
    CustodyEventRequest event = json.readValue(body, CustodyEventRequest.class);
    requireValid(event);
    CustodyEvent custodyEvent = CustodyEventRequestMapper.toEvent(event);
    CustodyReceipt receipt = ingestion.ingest(custodyEvent, body);
    logReceipt(receipt, custodyEvent.identity());
    if (receipt.outcome() == CustodyReceipt.Outcome.CONFLICT) {
      throw new ProviderEventConflict();
    }
    return ResponseEntity.status(HttpStatus.ACCEPTED)
        .body(
            Envelope.success(
                new Receipt(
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

  private static byte[] boundedBody(HttpServletRequest request) throws IOException {
    if (request.getContentLengthLong() > ReceivedCustodyEvent.MAX_BODY_BYTES) {
      throw new CustodyEventTooLarge();
    }
    try (InputStream input = request.getInputStream()) {
      byte[] body = input.readNBytes(ReceivedCustodyEvent.MAX_BODY_BYTES + 1);
      if (body.length > ReceivedCustodyEvent.MAX_BODY_BYTES) {
        throw new CustodyEventTooLarge();
      }
      return body;
    }
  }

  private void requireValid(CustodyEventRequest event) {
    Set<ConstraintViolation<CustodyEventRequest>> violations = validator.validate(event);
    Optional<String> firstInvalidField =
        violations.stream()
            .map(violation -> violation.getPropertyPath().toString())
            .min(Comparator.naturalOrder());
    if (firstInvalidField.isPresent()) {
      throw ApplicationProblem.invalid(SNAKE_CASE.translate(firstInvalidField.get()));
    }
  }

  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Receipt(String receiptId, String eventId, String acceptedAt) {}
}
