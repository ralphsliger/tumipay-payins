package com.tumipay.model.time;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

public final class TimestampPrecision {

  private TimestampPrecision() {}

  public static Instant canonical(Instant timestamp) {
    return Objects.requireNonNull(timestamp).truncatedTo(ChronoUnit.MICROS);
  }
}
