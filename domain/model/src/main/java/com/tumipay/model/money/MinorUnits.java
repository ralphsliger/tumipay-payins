package com.tumipay.model.money;

import com.tumipay.model.exception.DomainRuleViolation;
import java.math.BigInteger;
import java.util.Objects;

public record MinorUnits(BigInteger value) implements Comparable<MinorUnits> {

  private static final int TRANSFER_AMOUNT_BITS = 256;
  public static final BigInteger MAX_VALUE =
      BigInteger.TWO.pow(TRANSFER_AMOUNT_BITS).subtract(BigInteger.ONE);
  private static final int MAX_INTEGER_DIGITS = MAX_VALUE.toString().length();

  public MinorUnits {
    if (value == null || value.signum() <= 0 || value.compareTo(MAX_VALUE) > 0) {
      throw new DomainRuleViolation("Amount must be positive integer minor units within uint256");
    }
  }

  public static MinorUnits parse(String value) {
    if (value == null || value.length() > MAX_INTEGER_DIGITS || !value.matches("[1-9][0-9]*")) {
      throw new DomainRuleViolation("Amount must be a canonical positive integer string");
    }
    return new MinorUnits(new BigInteger(value));
  }

  public String asString() {
    return value.toString();
  }

  @Override
  public int compareTo(MinorUnits other) {
    return value.compareTo(Objects.requireNonNull(other).value);
  }
}
