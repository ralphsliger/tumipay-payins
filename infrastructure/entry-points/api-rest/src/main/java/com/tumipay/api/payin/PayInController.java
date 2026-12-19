package com.tumipay.api.payin;

import com.tumipay.api.shared.ApiErrors;
import com.tumipay.api.shared.Envelope;
import com.tumipay.api.shared.RequestValues;
import com.tumipay.model.creation.CreationOutcome;
import com.tumipay.usecase.creation.CreatePayInUseCase;
import com.tumipay.usecase.payin.QueryPayInUseCase;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/pay-ins")
public final class PayInController {
  private static final Logger LOGGER = LoggerFactory.getLogger(PayInController.class);
  private final CreatePayInUseCase creation;
  private final QueryPayInUseCase queries;
  private final CreationReplies replies;

  public PayInController(
      CreatePayInUseCase creation, QueryPayInUseCase queries, CreationReplies replies) {
    this.creation = creation;
    this.queries = queries;
    this.replies = replies;
  }

  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<?> create(
      @RequestBody CreatePayInRequest body,
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
      HttpServletRequest request) {
    RequestValues.query(request, Set.of());
    CreationOutcome outcome =
        creation.execute(CreationRequestMapper.toDetails(body), idempotencyKey);
    LOGGER
        .atInfo()
        .addKeyValue("pay_in_id", outcome.payInId())
        .addKeyValue("creation_status", outcome.status())
        .log("Pay-in creation handled");
    return switch (outcome.status()) {
      case ALLOCATED, PERMANENT_FAILURE -> completed(outcome.payInId());
      case BUSY ->
          pending(outcome, request, 409, "105", "Creation in progress", "CREATION_IN_PROGRESS");
      case RETRYABLE, RETRY_EXHAUSTED ->
          pending(
              outcome,
              request,
              503,
              "109",
              "Custody temporarily unavailable",
              "CUSTODY_TEMPORARILY_UNAVAILABLE");
    };
  }

  @GetMapping("/{pay_in_id}")
  public Envelope<PayInApiMapper.Detail> detail(
      @PathVariable("pay_in_id") String payInId, HttpServletRequest request) {
    RequestValues.query(request, Set.of());
    return PayInApiMapper.detail(queries.detail(RequestValues.identifier(payInId, "pay_in_id")));
  }

  @GetMapping("/{pay_in_id}/state-history")
  public Envelope<PayInApiMapper.Page<PayInApiMapper.History>> history(
      @PathVariable("pay_in_id") String payInId, HttpServletRequest request) {
    RequestValues.query(request, Set.of("limit", "cursor"));
    UUID parent = RequestValues.identifier(payInId, "pay_in_id");
    return PayInApiMapper.history(
        queries.history(
            parent,
            RequestValues.limit(request.getParameter("limit")),
            PayInCursorCodec.history(request.getParameter("cursor"), parent)));
  }

  @GetMapping("/{pay_in_id}/transfers")
  public Envelope<PayInApiMapper.Page<PayInApiMapper.Transfer>> transfers(
      @PathVariable("pay_in_id") String payInId, HttpServletRequest request) {
    RequestValues.query(request, Set.of("limit", "cursor"));
    UUID parent = RequestValues.identifier(payInId, "pay_in_id");
    return PayInApiMapper.transfers(
        queries.transfers(
            parent,
            RequestValues.limit(request.getParameter("limit")),
            PayInCursorCodec.transfers(request.getParameter("cursor"), parent)));
  }

  private ResponseEntity<byte[]> completed(UUID payInId) {
    CreationReplies.Reply reply = replies.find(payInId);
    ResponseEntity.BodyBuilder response =
        ResponseEntity.status(reply.status()).contentType(MediaType.APPLICATION_JSON);
    if (reply.status() == 201) {
      response.location(URI.create("/api/v1/pay-ins/" + payInId));
    }
    return response.body(reply.body());
  }

  private static ResponseEntity<?> pending(
      CreationOutcome outcome,
      HttpServletRequest request,
      int status,
      String code,
      String message,
      String error) {
    return ResponseEntity.status(status)
        .contentType(MediaType.APPLICATION_JSON)
        .header("Retry-After", Long.toString(Math.max(1, outcome.retryAfterSeconds())))
        .body(
            ApiErrors.envelope(
                code,
                message,
                error,
                RequestValues.correlation(request),
                outcome.payInId(),
                List.of()));
  }
}
