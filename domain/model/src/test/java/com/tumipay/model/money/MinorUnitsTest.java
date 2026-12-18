package com.tumipay.model.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.DomainRuleViolation;
import java.math.BigInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class MinorUnitsTest {

  @Test
  void shouldPreserveEveryDigitAtTheUint256Boundary() {
    MinorUnits amount = MinorUnits.parse(MinorUnits.MAX_VALUE.toString());

    assertThat(amount.value()).isEqualTo(BigInteger.TWO.pow(256).subtract(BigInteger.ONE));
    assertThat(amount.asString()).isEqualTo(MinorUnits.MAX_VALUE.toString());
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"0", "-1", "+1", "01", "1.0", "1e6", " 1", "1 ", "１２", "abc"})
  void shouldRejectNonCanonicalMinorUnits(String value) {
    assertThatThrownBy(() -> MinorUnits.parse(value)).isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void shouldRejectOverflowRatherThanRoundOrTruncate() {
    BigInteger overflow = MinorUnits.MAX_VALUE.add(BigInteger.ONE);

    assertThatThrownBy(() -> new MinorUnits(overflow)).isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(() -> MinorUnits.parse(overflow.toString()))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void shouldRejectInvalidDirectConstruction() {
    assertThatThrownBy(() -> new MinorUnits(null)).isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(() -> new MinorUnits(BigInteger.ZERO))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(() -> new MinorUnits(BigInteger.ONE.negate()))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void shouldCompareExactIntegerAmounts() {
    assertThat(MinorUnits.parse("99999999")).isLessThan(MinorUnits.parse("100000000"));
    assertThat(MinorUnits.parse("100000000"))
        .isEqualTo(new MinorUnits(new BigInteger("100000000")));
  }
}
