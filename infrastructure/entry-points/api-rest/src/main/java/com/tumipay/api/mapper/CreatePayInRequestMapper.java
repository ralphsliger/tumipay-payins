package com.tumipay.api.mapper;

import com.tumipay.api.request.CreatePayInRequest;
import com.tumipay.api.validation.RequestParameters;
import com.tumipay.model.creation.CreationDetails;
import com.tumipay.model.creation.PayerDetails;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.money.MinorUnits;
import java.net.URI;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

public final class CreatePayInRequestMapper {

  private CreatePayInRequestMapper() {}

  public static CreationDetails toDetails(CreatePayInRequest request) {
    return new CreationDetails(
        RequestParameters.identifier(request.merchantId(), "merchant_id"),
        request.clientOrderId(),
        amount(request.expectedAmount()),
        request.assetCode(),
        request.networkCode(),
        request.countryCode(),
        webhook(request.webhookUrl()),
        payer(request.payer()),
        Objects.requireNonNullElse(request.description(), ""),
        expiration(request.expirationMinutes()),
        Objects.requireNonNullElse(request.metadata(), Map.of()));
  }

  private static MinorUnits amount(String value) {
    if (value == null) {
      throw ApplicationProblem.invalid("expected_amount");
    }
    try {
      return MinorUnits.parse(value);
    } catch (DomainRuleViolation exception) {
      throw ApplicationProblem.invalid("expected_amount");
    }
  }

  private static URI webhook(String value) {
    if (value == null) {
      throw ApplicationProblem.invalid("webhook_url");
    }
    try {
      return URI.create(value);
    } catch (IllegalArgumentException exception) {
      throw ApplicationProblem.invalid("webhook_url");
    }
  }

  private static PayerDetails payer(CreatePayInRequest.Payer payer) {
    if (payer == null) {
      throw ApplicationProblem.invalid("payer");
    }
    return new PayerDetails(
        payer.documentType(),
        payer.documentNumber(),
        payer.fullName(),
        payer.email(),
        Optional.ofNullable(payer.declaredWallet()));
  }

  private static OptionalInt expiration(Integer minutes) {
    return minutes == null ? OptionalInt.empty() : OptionalInt.of(minutes);
  }
}
