package com.tumipay.model.payin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class PayInStateTest {

  @ParameterizedTest
  @MethodSource("transitionMatrix")
  void allStatePairsFollowExplicitMatrix(PayInState from, PayInState to, boolean allowed) {
    assertThat(from.canTransitionTo(to)).isEqualTo(allowed);
  }

  static Stream<Arguments> transitionMatrix() {
    Map<PayInState, Set<PayInState>> allowed =
        Map.of(
            PayInState.CREATED,
                Set.of(PayInState.AWAITING_PAYMENT, PayInState.EXPIRED, PayInState.FAILED),
            PayInState.AWAITING_PAYMENT,
                Set.of(
                    PayInState.DETECTED,
                    PayInState.CONFIRMED,
                    PayInState.EXPIRED,
                    PayInState.ON_HOLD,
                    PayInState.FAILED),
            PayInState.DETECTED,
                Set.of(
                    PayInState.CONFIRMED,
                    PayInState.AWAITING_PAYMENT,
                    PayInState.ON_HOLD,
                    PayInState.FAILED),
            PayInState.CONFIRMED,
                Set.of(
                    PayInState.SETTLED,
                    PayInState.AWAITING_PAYMENT,
                    PayInState.ON_HOLD,
                    PayInState.FAILED),
            PayInState.SETTLED, Set.of(PayInState.ON_HOLD),
            PayInState.EXPIRED,
                Set.of(
                    PayInState.DETECTED,
                    PayInState.CONFIRMED,
                    PayInState.AWAITING_PAYMENT,
                    PayInState.ON_HOLD,
                    PayInState.FAILED),
            PayInState.ON_HOLD, Set.of(PayInState.AWAITING_PAYMENT),
            PayInState.FAILED, Set.of(PayInState.ON_HOLD));
    return Stream.of(PayInState.values())
        .flatMap(
            from ->
                Stream.of(PayInState.values())
                    .map(to -> Arguments.of(from, to, allowed.get(from).contains(to))));
  }
}
