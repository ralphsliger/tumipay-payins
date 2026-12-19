package com.tumipay.model.creation;

import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.money.MinorUnits;
import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

public record CreationDetails(
    UUID merchantId,
    String clientOrderId,
    MinorUnits expectedAmount,
    String assetCode,
    String networkCode,
    String countryCode,
    URI webhookUrl,
    PayerDetails payer,
    String description,
    OptionalInt expirationMinutes,
    Map<String, String> metadata) {

  private static final Set<String> COUNTRIES = Set.copyOf(Arrays.asList(Locale.getISOCountries()));

  public CreationDetails {
    Objects.requireNonNull(merchantId);
    Objects.requireNonNull(expectedAmount);
    Objects.requireNonNull(payer);
    Objects.requireNonNull(expirationMinutes);
    validateIdentifiers(clientOrderId, assetCode, networkCode, countryCode);
    if (webhookUrl == null || webhookUrl.toString().length() > 2048) {
      throw ApplicationProblem.invalid("webhook_url");
    }
    if (description == null || description.length() > 512) {
      throw ApplicationProblem.invalid("description");
    }
    if (expirationMinutes.isPresent()
        && (expirationMinutes.getAsInt() < 1 || expirationMinutes.getAsInt() > 1440)) {
      throw ApplicationProblem.invalid("expiration_minutes");
    }
    validateMetadata(metadata);
    metadata = Map.copyOf(metadata);
  }

  private static void validateIdentifiers(
      String clientOrderId, String assetCode, String networkCode, String countryCode) {
    if (clientOrderId == null || clientOrderId.isBlank() || clientOrderId.length() > 128) {
      throw ApplicationProblem.invalid("client_order_id");
    }
    if (assetCode == null || !assetCode.matches("[A-Z][A-Z0-9]{0,15}")) {
      throw ApplicationProblem.invalid("asset_code");
    }
    if (networkCode == null || !networkCode.matches("[A-Z][A-Z0-9_]{0,31}")) {
      throw ApplicationProblem.invalid("network_code");
    }
    if (countryCode == null || !COUNTRIES.contains(countryCode)) {
      throw ApplicationProblem.invalid("country_code");
    }
  }

  private static void validateMetadata(Map<String, String> metadata) {
    if (metadata == null || metadata.size() > 20) {
      throw ApplicationProblem.invalid("metadata");
    }
    for (Map.Entry<String, String> entry : metadata.entrySet()) {
      if (entry.getKey() == null || entry.getKey().isEmpty() || entry.getKey().length() > 64) {
        throw ApplicationProblem.invalid("metadata");
      }
      if (entry.getValue() == null || entry.getValue().length() > 256) {
        throw ApplicationProblem.invalid("metadata");
      }
    }
  }
}
