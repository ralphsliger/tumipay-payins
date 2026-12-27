package com.tumipay.api.controller;

import com.tumipay.api.filter.CorrelationIdFilter;
import com.tumipay.api.mapper.CreatePayInRequestMapper;
import com.tumipay.api.mapper.CreationResponseMapper;
import com.tumipay.api.mapper.PayInCursorCodec;
import com.tumipay.api.mapper.PayInResponseMapper;
import com.tumipay.api.request.CreatePayInRequest;
import com.tumipay.api.response.CreationReplies;
import com.tumipay.api.response.Envelope;
import com.tumipay.api.response.PageResponse;
import com.tumipay.api.response.PayInDetailResponse;
import com.tumipay.api.response.StateHistoryResponse;
import com.tumipay.api.response.TransferResponse;
import com.tumipay.api.validation.RequestParameters;
import com.tumipay.model.creation.CreationDetails;
import com.tumipay.model.creation.CreationOutcome;
import com.tumipay.usecase.createpayin.CreatePayInUseCase;
import com.tumipay.usecase.querypayin.QueryPayInUseCase;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/pay-ins")
@RequiredArgsConstructor
public final class PayInController {

  private static final Logger LOGGER = LoggerFactory.getLogger(PayInController.class);

  private final CreatePayInUseCase createPayInUseCase;
  private final QueryPayInUseCase queryPayInUseCase;
  private final CreationReplies creationReplies;

  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<?> create(
      @RequestBody CreatePayInRequest request,
      @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
      @RequestAttribute(CorrelationIdFilter.CORRELATION_ATTRIBUTE) String correlationId) {
    CreationDetails details = CreatePayInRequestMapper.toDetails(request);
    CreationOutcome outcome = createPayInUseCase.execute(details, idempotencyKey);
    logOutcome(outcome);
    if (outcome.isCompleted()) {
      return CreationResponseMapper.completed(
          outcome.payInId(), creationReplies.find(outcome.payInId()));
    }
    return CreationResponseMapper.pending(outcome, correlationId);
  }

  @GetMapping("/{pay_in_id}")
  public Envelope<PayInDetailResponse> detail(@PathVariable("pay_in_id") String payInId) {
    UUID id = RequestParameters.identifier(payInId, "pay_in_id");
    return PayInResponseMapper.detail(queryPayInUseCase.detail(id));
  }

  @GetMapping("/{pay_in_id}/state-history")
  public Envelope<PageResponse<StateHistoryResponse>> history(
      @PathVariable("pay_in_id") String payInId,
      @RequestParam(name = "limit", required = false) String limit,
      @RequestParam(name = "cursor", required = false) String cursor) {
    UUID id = RequestParameters.identifier(payInId, "pay_in_id");
    return PayInResponseMapper.history(
        queryPayInUseCase.history(
            id, RequestParameters.limit(limit), PayInCursorCodec.history(cursor, id)));
  }

  @GetMapping("/{pay_in_id}/transfers")
  public Envelope<PageResponse<TransferResponse>> transfers(
      @PathVariable("pay_in_id") String payInId,
      @RequestParam(name = "limit", required = false) String limit,
      @RequestParam(name = "cursor", required = false) String cursor) {
    UUID id = RequestParameters.identifier(payInId, "pay_in_id");
    return PayInResponseMapper.transfers(
        queryPayInUseCase.transfers(
            id, RequestParameters.limit(limit), PayInCursorCodec.transfers(cursor, id)));
  }

  private static void logOutcome(CreationOutcome outcome) {
    LOGGER
        .atInfo()
        .addKeyValue("pay_in_id", outcome.payInId())
        .addKeyValue("creation_status", outcome.status())
        .log("Pay-in creation handled");
  }
}
