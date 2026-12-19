package com.tumipay.model.exception;

import java.io.Serial;
import java.util.List;

public final class ApplicationProblem extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  public enum Kind {
    INVALID_REQUEST,
    MERCHANT_NOT_FOUND,
    UNSUPPORTED_ASSET_NETWORK,
    IDEMPOTENCY_CONFLICT,
    CLIENT_ORDER_CONFLICT,
    PAY_IN_NOT_FOUND,
    ASSET_NOT_FOUND,
    STORAGE_UNAVAILABLE
  }

  private final Kind kind;
  private final List<String> fields;

  public ApplicationProblem(Kind kind) {
    this(kind, List.of());
  }

  public ApplicationProblem(Kind kind, List<String> fields) {
    super(kind.name());
    this.kind = kind;
    this.fields = List.copyOf(fields);
  }

  public static ApplicationProblem invalid(String field) {
    return new ApplicationProblem(Kind.INVALID_REQUEST, List.of(field));
  }

  public Kind kind() {
    return kind;
  }

  public List<String> fields() {
    return fields;
  }
}
