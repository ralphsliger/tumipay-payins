package com.tumipay.api.shared;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.exc.StreamConstraintsException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.tumipay.api.custodyevent.CustodyEventTooLarge;
import com.tumipay.api.custodyevent.InvalidCustodySignature;
import com.tumipay.api.custodyevent.ProviderEventConflict;
import com.tumipay.api.custodyevent.UnsupportedContentEncoding;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.exception.DomainRuleViolation;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public final class ApiExceptionHandler {
  private static final Logger LOGGER = LoggerFactory.getLogger(ApiExceptionHandler.class);
  private static final ErrorSpec INVALID_REQUEST =
      new ErrorSpec(400, "100", "Invalid request", "INVALID_REQUEST");
  private static final ErrorSpec RESOURCE_NOT_FOUND =
      new ErrorSpec(404, "112", "Resource not found", "RESOURCE_NOT_FOUND");
  private static final ErrorSpec REQUEST_TOO_LARGE =
      new ErrorSpec(413, "113", "Request too large", "REQUEST_TOO_LARGE");
  private static final PropertyNamingStrategies.SnakeCaseStrategy SNAKE_CASE =
      new PropertyNamingStrategies.SnakeCaseStrategy();
  private static final Set<String> SAFE_FIELDS =
      Set.of(
          "body",
          "query",
          "cursor",
          "limit",
          "pay_in_id",
          "merchant_id",
          "client_order_id",
          "expected_amount",
          "asset_code",
          "network_code",
          "country_code",
          "webhook_url",
          "payer",
          "description",
          "expiration_minutes",
          "metadata",
          "Idempotency-Key",
          "document_type",
          "document_number",
          "full_name",
          "email",
          "declared_wallet",
          "payer.document_type",
          "payer.document_number",
          "payer.full_name",
          "payer.email",
          "payer.declared_wallet",
          "event_id",
          "event_type",
          "tx_hash",
          "log_index",
          "from_address",
          "to_address",
          "token_contract",
          "amount",
          "block_number",
          "confirmations",
          "occurred_at",
          "event_at");

  @ExceptionHandler(ApplicationProblem.class)
  public ResponseEntity<?> creation(ApplicationProblem problem, HttpServletRequest request) {
    ErrorSpec spec =
        switch (problem.kind()) {
          case INVALID_REQUEST -> INVALID_REQUEST;
          case MERCHANT_NOT_FOUND ->
              new ErrorSpec(404, "102", "Merchant not found", "MERCHANT_NOT_FOUND");
          case UNSUPPORTED_ASSET_NETWORK ->
              new ErrorSpec(
                  422, "101", "Unsupported asset and network", "UNSUPPORTED_ASSET_NETWORK");
          case IDEMPOTENCY_CONFLICT ->
              new ErrorSpec(409, "103", "Idempotency key conflict", "IDEMPOTENCY_CONFLICT");
          case CLIENT_ORDER_CONFLICT ->
              new ErrorSpec(409, "104", "Client order conflict", "CLIENT_ORDER_CONFLICT");
          case PAY_IN_NOT_FOUND ->
              new ErrorSpec(404, "106", "Pay-in not found", "PAY_IN_NOT_FOUND");
          case ASSET_NOT_FOUND -> RESOURCE_NOT_FOUND;
          case STORAGE_UNAVAILABLE ->
              new ErrorSpec(503, "111", "Storage unavailable", "STORAGE_UNAVAILABLE");
        };
    return response(
        spec,
        request,
        problem.fields().stream().filter(SAFE_FIELDS::contains).distinct().limit(30).toList());
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<?> unreadable(
      HttpMessageNotReadableException exception, HttpServletRequest request) {
    if (exception.getMostSpecificCause() instanceof StreamConstraintsException constraint
        && exceedsDocumentLength(constraint)) {
      return response(REQUEST_TOO_LARGE, request, List.of());
    }
    return response(INVALID_REQUEST, request, List.of(rejectedField(exception.getCause())));
  }

  @ExceptionHandler(JsonProcessingException.class)
  public ResponseEntity<?> unreadableEvent(
      JsonProcessingException exception, HttpServletRequest request) {
    if (exception instanceof StreamConstraintsException constraint
        && exceedsDocumentLength(constraint)) {
      return response(REQUEST_TOO_LARGE, request, List.of());
    }
    return response(INVALID_REQUEST, request, List.of(rejectedField(exception)));
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<?> invalidArgument(
      MethodArgumentNotValidException exception, HttpServletRequest request) {
    List<String> fields =
        exception.getFieldErrors().stream()
            .map(FieldError::getField)
            .sorted()
            .limit(1)
            .map(SNAKE_CASE::translate)
            .filter(SAFE_FIELDS::contains)
            .toList();
    return response(INVALID_REQUEST, request, fields);
  }

  @ExceptionHandler(CustodyEventTooLarge.class)
  public ResponseEntity<?> tooLarge(HttpServletRequest request) {
    return response(REQUEST_TOO_LARGE, request, List.of());
  }

  @ExceptionHandler(InvalidCustodySignature.class)
  public ResponseEntity<?> invalidSignature(HttpServletRequest request) {
    return response(
        new ErrorSpec(401, "107", "Invalid signature", "INVALID_SIGNATURE"), request, List.of());
  }

  @ExceptionHandler(ProviderEventConflict.class)
  public ResponseEntity<?> providerEventConflict(HttpServletRequest request) {
    return response(
        new ErrorSpec(409, "108", "Provider event conflict", "PROVIDER_EVENT_CONFLICT"),
        request,
        List.of());
  }

  @ExceptionHandler({HttpMediaTypeNotSupportedException.class, UnsupportedContentEncoding.class})
  public ResponseEntity<?> unsupportedMediaType(HttpServletRequest request) {
    return response(
        new ErrorSpec(415, "100", "Unsupported representation", "INVALID_REQUEST"),
        request,
        List.of());
  }

  @ExceptionHandler({DomainRuleViolation.class, IOException.class})
  public ResponseEntity<?> invalid(HttpServletRequest request) {
    return response(INVALID_REQUEST, request, List.of());
  }

  @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
  public ResponseEntity<?> methodNotAllowed(HttpServletRequest request) {
    return response(
        new ErrorSpec(405, "100", "Method not allowed", "INVALID_REQUEST"), request, List.of());
  }

  @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
  public ResponseEntity<?> notAcceptable(HttpServletRequest request) {
    return response(
        new ErrorSpec(406, "100", "Not acceptable", "INVALID_REQUEST"), request, List.of());
  }

  @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
  public ResponseEntity<?> missing(HttpServletRequest request) {
    return response(RESOURCE_NOT_FOUND, request, List.of());
  }

  @ExceptionHandler(RuntimeException.class)
  public ResponseEntity<?> internal(RuntimeException failure, HttpServletRequest request) {
    LOGGER.error(
        "Unexpected failure for correlation {}", RequestValues.correlation(request), failure);
    return response(
        new ErrorSpec(500, "114", "Internal error", "INTERNAL_ERROR"), request, List.of());
  }

  private static boolean exceedsDocumentLength(StreamConstraintsException constraint) {
    return constraint.getMessage() != null && constraint.getMessage().startsWith("Document length");
  }

  private static String rejectedField(Throwable cause) {
    if (!(cause instanceof JsonMappingException mapping)
        || cause instanceof UnrecognizedPropertyException) {
      return "body";
    }
    List<String> names =
        mapping.getPath().stream()
            .map(JsonMappingException.Reference::getFieldName)
            .filter(Objects::nonNull)
            .limit(2)
            .toList();
    String nested = String.join(".", names);
    if (SAFE_FIELDS.contains(nested)) {
      return nested;
    }
    return names.isEmpty() || !SAFE_FIELDS.contains(names.getFirst()) ? "body" : names.getFirst();
  }

  private static ResponseEntity<?> response(
      ErrorSpec spec, HttpServletRequest request, List<String> fields) {
    return ResponseEntity.status(spec.status())
        .contentType(MediaType.APPLICATION_JSON)
        .body(
            ApiErrors.envelope(
                spec.code(),
                spec.message(),
                spec.error(),
                RequestValues.correlation(request),
                null,
                fields));
  }

  private record ErrorSpec(int status, String code, String message, String error) {}
}
