package com.tumipay.model.creation;

import com.tumipay.model.exception.ApplicationProblem;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

public record PayerDetails(
    String documentType,
    String documentNumber,
    String fullName,
    String email,
    Optional<String> declaredWallet) {

  public PayerDetails {
    requireText(documentType, 32, "payer.document_type");
    requireText(documentNumber, 64, "payer.document_number");
    requireText(fullName, 200, "payer.full_name");
    requireText(email, 254, "payer.email");
    if (email.length() < 3 || !email.matches("[^\\s@]+@[^\\s@]+")) {
      throw ApplicationProblem.invalid("payer.email");
    }
    Objects.requireNonNull(declaredWallet);
    if (declaredWallet.isPresent() && !declaredWallet.get().matches("0x[0-9a-fA-F]{40}")) {
      throw ApplicationProblem.invalid("payer.declared_wallet");
    }
    declaredWallet = declaredWallet.map(value -> value.toLowerCase(Locale.ROOT));
  }

  private static void requireText(String value, int maximum, String field) {
    if (value == null || value.isBlank() || value.length() > maximum) {
      throw ApplicationProblem.invalid(field);
    }
  }
}
