package com.tumipay.persistence.mapper;

import com.tumipay.model.money.MinorUnits;
import java.math.BigDecimal;
import java.math.BigInteger;

public final class NumericColumn {

  private NumericColumn() {}

  public static MinorUnits minorUnits(Object value) {
    return new MinorUnits(
        value instanceof BigDecimal decimal ? decimal.toBigIntegerExact() : (BigInteger) value);
  }
}
