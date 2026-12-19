package com.tumipay.api.mapper;

import com.tumipay.api.validation.RequestParameters;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.payin.query.HistoryPage;
import com.tumipay.model.payin.query.TransferPage;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

public final class PayInCursorCodec {
  private PayInCursorCodec() {}

  public static String encode(HistoryPage.Cursor cursor) {
    return encode("h1|" + cursor.payInId() + "|" + cursor.sequence());
  }

  public static String encode(TransferPage.Cursor cursor) {
    return encode("t1|" + cursor.payInId() + "|" + cursor.recordedAt() + "|" + cursor.transferId());
  }

  public static Optional<HistoryPage.Cursor> history(String value, UUID parent) {
    if (value == null) {
      return Optional.empty();
    }
    String[] parts = decode(value, "h1", parent, 3);
    if (!parts[2].matches("[1-9][0-9]{0,18}")) {
      throw ApplicationProblem.invalid("cursor");
    }
    try {
      long sequence = Long.parseLong(parts[2]);
      return Optional.of(new HistoryPage.Cursor(parent, sequence));
    } catch (NumberFormatException exception) {
      throw ApplicationProblem.invalid("cursor");
    }
  }

  public static Optional<TransferPage.Cursor> transfers(String value, UUID parent) {
    if (value == null) {
      return Optional.empty();
    }
    String[] parts = decode(value, "t1", parent, 4);
    try {
      return Optional.of(
          new TransferPage.Cursor(
              parent, Instant.parse(parts[2]), RequestParameters.identifier(parts[3], "cursor")));
    } catch (IllegalArgumentException | DateTimeParseException exception) {
      throw ApplicationProblem.invalid("cursor");
    }
  }

  private static String encode(String value) {
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(value.getBytes(StandardCharsets.UTF_8));
  }

  private static String[] decode(String value, String endpoint, UUID parent, int count) {
    if (value.length() > 512 || !value.matches("[A-Za-z0-9_-]+")) {
      throw ApplicationProblem.invalid("cursor");
    }
    try {
      String decoded = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
      String[] parts = decoded.split("\\|", -1);
      if (!encode(decoded).equals(value) || parts.length != count) {
        throw ApplicationProblem.invalid("cursor");
      }
      if (!parts[0].equals(endpoint) || !parts[1].equals(parent.toString())) {
        throw ApplicationProblem.invalid("cursor");
      }
      return parts;
    } catch (IllegalArgumentException exception) {
      throw ApplicationProblem.invalid("cursor");
    }
  }
}
