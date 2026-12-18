package com.tumipay.model.payin;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.fixture.PayInFixture;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class PayInTransitionTest {

  @ParameterizedTest
  @MethodSource("invalidTransitions")
  void transitionRejectsItsSpecificHistoryOrAccountingInconsistency(
      long sequence,
      Optional<PayInState> previous,
      PayInState state,
      Set<HoldReason> reasons,
      TransitionReason reason,
      FinancialEffect effect,
      String message) {
    assertThatThrownBy(
            () ->
                new PayInTransition(
                    sequence, previous, state, reasons, reason, PayInFixture.PROCESSED_AT, effect))
        .isInstanceOf(DomainRuleViolation.class)
        .hasMessage(message);
  }

  static Stream<Arguments> invalidTransitions() {
    return Stream.of(
        Arguments.of(
            0L,
            Optional.empty(),
            PayInState.CREATED,
            Set.of(),
            TransitionReason.CREATED,
            FinancialEffect.NONE,
            "Transition sequence or hold reasons are invalid"),
        Arguments.of(
            2L,
            Optional.of(PayInState.AWAITING_PAYMENT),
            PayInState.ON_HOLD,
            Set.of(),
            TransitionReason.QUARANTINED,
            FinancialEffect.NONE,
            "Transition sequence or hold reasons are invalid"),
        Arguments.of(
            2L,
            Optional.of(PayInState.CREATED),
            PayInState.AWAITING_PAYMENT,
            Set.of(HoldReason.MULTIPLE_TRANSFERS),
            TransitionReason.ADDRESS_ASSIGNED,
            FinancialEffect.NONE,
            "Transition sequence or hold reasons are invalid"),
        Arguments.of(
            2L,
            Optional.empty(),
            PayInState.CREATED,
            Set.of(),
            TransitionReason.CREATED,
            FinancialEffect.NONE,
            "Only the initial created transition has no previous state"),
        Arguments.of(
            1L,
            Optional.empty(),
            PayInState.CREATED,
            Set.of(),
            TransitionReason.ADDRESS_ASSIGNED,
            FinancialEffect.NONE,
            "Only the initial created transition has no previous state"),
        Arguments.of(
            4L,
            Optional.of(PayInState.CONFIRMED),
            PayInState.SETTLED,
            Set.of(),
            TransitionReason.SETTLEMENT_POSTED,
            FinancialEffect.NONE,
            "Only settlement transitions can post settlement accounting"),
        Arguments.of(
            3L,
            Optional.of(PayInState.AWAITING_PAYMENT),
            PayInState.CONFIRMED,
            Set.of(),
            TransitionReason.CONFIRMATIONS_REACHED,
            FinancialEffect.SETTLEMENT,
            "Only settlement transitions can post settlement accounting"),
        Arguments.of(
            3L,
            Optional.of(PayInState.AWAITING_PAYMENT),
            PayInState.ON_HOLD,
            Set.of(HoldReason.REORGANIZED),
            TransitionReason.SETTLEMENT_REVERSED,
            FinancialEffect.REVERSAL,
            "Reversal requires a settled or held payment entering hold"));
  }
}
