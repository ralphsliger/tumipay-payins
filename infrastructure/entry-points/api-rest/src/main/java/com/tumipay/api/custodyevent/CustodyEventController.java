package com.tumipay.api.custodyevent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.tumipay.api.payin.PayInApiMapper;
import com.tumipay.model.creation.CreationProblem;
import com.tumipay.model.custodyevent.CustodyReceipt;
import com.tumipay.usecase.ingestcustodyevent.IngestCustodyEventUseCase;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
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

  private static final int MAXIMUM_BODY_BYTES = 32768;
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
  public ResponseEntity<PayInApiMapper.Envelope<Receipt>> ingest(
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
    CustodyReceipt receipt = ingestion.ingest(CustodyEventRequestMapper.toEvent(event), body);
    if (receipt.outcome() == CustodyReceipt.Outcome.CONFLICT) {
      throw new ProviderEventConflict();
    }
    return ResponseEntity.status(HttpStatus.ACCEPTED)
        .body(
            new PayInApiMapper.Envelope<>(
                "000",
                "Successful operation",
                new Receipt(
                    receipt.receiptId().toString(),
                    receipt.eventId(),
                    receipt.acceptedAt().toString())));
  }

  private static byte[] boundedBody(HttpServletRequest request) throws IOException {
    if (request.getContentLengthLong() > MAXIMUM_BODY_BYTES) {
      throw new CustodyEventTooLarge();
    }
    try (InputStream input = request.getInputStream()) {
      byte[] body = input.readNBytes(MAXIMUM_BODY_BYTES + 1);
      if (body.length > MAXIMUM_BODY_BYTES) {
        throw new CustodyEventTooLarge();
      }
      return body;
    }
  }

  private void requireValid(CustodyEventRequest event) {
    Set<ConstraintViolation<CustodyEventRequest>> violations = validator.validate(event);
    if (!violations.isEmpty()) {
      String field = violations.iterator().next().getPropertyPath().toString();
      throw CreationProblem.invalid(SNAKE_CASE.translate(field));
    }
  }

  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Receipt(String receiptId, String eventId, String acceptedAt) {}
}
