package com.tumipay.api.mapper;

import com.tumipay.api.response.ApiErrors;
import com.tumipay.api.response.CreationReply;
import com.tumipay.api.response.Envelope;
import com.tumipay.api.response.ErrorResponse;
import com.tumipay.model.creation.CreationOutcome;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

public final class CreationResponseMapper {

  private static final int CREATED = 201;

  private CreationResponseMapper() {}

  public static ResponseEntity<byte[]> completed(UUID payInId, CreationReply reply) {
    ResponseEntity.BodyBuilder response =
        ResponseEntity.status(reply.status()).contentType(MediaType.APPLICATION_JSON);
    if (reply.status() == CREATED) {
      response.location(URI.create("/api/v1/pay-ins/" + payInId));
    }
    return response.body(reply.body());
  }

  public static ResponseEntity<Envelope<ErrorResponse>> pending(
      CreationOutcome outcome, String correlationId) {
    return switch (outcome.status()) {
      case BUSY ->
          pending(
              outcome, correlationId, 409, "105", "Creation in progress", "CREATION_IN_PROGRESS");
      case RETRYABLE, RETRY_EXHAUSTED ->
          pending(
              outcome,
              correlationId,
              503,
              "109",
              "Custody temporarily unavailable",
              "CUSTODY_TEMPORARILY_UNAVAILABLE");
      case ALLOCATED, PERMANENT_FAILURE ->
          throw new IllegalArgumentException("Completed creation has a stored reply");
    };
  }

  private static ResponseEntity<Envelope<ErrorResponse>> pending(
      CreationOutcome outcome,
      String correlationId,
      int status,
      String code,
      String message,
      String error) {
    return ResponseEntity.status(status)
        .contentType(MediaType.APPLICATION_JSON)
        .header(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, outcome.retryAfterSeconds())))
        .body(
            ApiErrors.envelope(code, message, error, correlationId, outcome.payInId(), List.of()));
  }
}
