package com.tumipay.model.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.asset.ConfirmationPolicy;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.fixture.OnChainTransferFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OnChainTransferTest {

  @ParameterizedTest
  @CsvSource({"false,false", "false,true", "true,false", "true,true"})
  void shouldRestoreCanonicalFlagsWithoutInventingObservations(
      boolean reorganized, boolean conflicting) {
    OnChainTransfer restored =
        OnChainTransfer.restore(
            OnChainTransferFixture.facts(),
            12,
            OnChainTransferFixture.EVENT_AT.plusNanos(999),
            reorganized,
            conflicting);

    assertThat(restored.isReorganized()).isEqualTo(reorganized);
    assertThat(restored.hasConflictingFacts()).isEqualTo(conflicting);
    assertThat(restored.confirmations()).isEqualTo(12);
    assertThat(restored.lastEventAt()).isEqualTo(OnChainTransferFixture.EVENT_AT);
    assertThat(restored.isConfirmedBy(new ConfirmationPolicy("ETHEREUM", 12)))
        .isEqualTo(!reorganized && !conflicting);
    assertThat(new TransferChange(restored, restored).becameReorganized()).isFalse();
  }

  @Test
  void shouldRestoreTerminalConflictedStateAndPreserveMonotonicChangeRules() {
    OnChainTransfer original = OnChainTransferFixture.transfer(12);
    OnChainTransfer restored =
        OnChainTransfer.restore(original.facts(), 12, original.lastEventAt(), true, true);

    assertThat(new TransferChange(original, restored).becameReorganized()).isTrue();
    assertThat(
            restored.updateConfirmations(
                restored.facts(), 1000, original.lastEventAt().plusSeconds(1)))
        .isSameAs(restored);
    assertThatThrownBy(() -> new TransferChange(restored, original))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void shouldRejectInvalidRestoredObservationValues() {
    assertThatThrownBy(
            () ->
                OnChainTransfer.restore(
                    OnChainTransferFixture.facts(),
                    -1,
                    OnChainTransferFixture.EVENT_AT,
                    true,
                    false))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(
            () ->
                OnChainTransfer.restore(
                    OnChainTransferFixture.facts(),
                    1,
                    OnChainTransferFixture.OCCURRED_AT.minusNanos(1),
                    true,
                    false))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void shouldConfirmOnlyAtItsOwnNetworkThreshold() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(11);
    OnChainTransfer confirmed =
        transfer.updateConfirmations(
            transfer.facts(), 12, OnChainTransferFixture.EVENT_AT.plusSeconds(1));

    assertThat(transfer.isConfirmedBy(new ConfirmationPolicy("ETHEREUM", 12))).isFalse();
    assertThat(confirmed.isConfirmedBy(new ConfirmationPolicy("ETHEREUM", 12))).isTrue();
    assertThat(confirmed.isConfirmedBy(new ConfirmationPolicy("POLYGON", 1))).isFalse();
    assertThat(transfer.confirmations()).isEqualTo(11);
  }

  @Test
  void shouldIgnoreOlderMatchingDetectionAfterConfirmations() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);

    OnChainTransfer result =
        transfer.updateConfirmations(
            transfer.facts(), 0, OnChainTransferFixture.EVENT_AT.minusSeconds(1));

    assertThat(result).isSameAs(transfer);
    assertThat(result.hasConflictingFacts()).isFalse();
  }

  @Test
  void shouldQuarantineNewerUnexplainedConfirmationDecrease() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);

    OnChainTransfer result =
        transfer.updateConfirmations(
            transfer.facts(), 11, OnChainTransferFixture.EVENT_AT.plusSeconds(1));

    assertThat(result.hasConflictingFacts()).isTrue();
    assertThat(result.confirmations()).isEqualTo(12);
    assertThat(result.isConfirmedBy(new ConfirmationPolicy("ETHEREUM", 12))).isFalse();
  }

  @Test
  void shouldTreatAHigherCountSharingTheLastEventAtAsProgress() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(2);

    OnChainTransfer result =
        transfer.updateConfirmations(transfer.facts(), 12, OnChainTransferFixture.EVENT_AT);

    assertThat(result.confirmations()).isEqualTo(12);
    assertThat(result.lastEventAt()).isEqualTo(OnChainTransferFixture.EVENT_AT);
    assertThat(result.hasConflictingFacts()).isFalse();
    assertThat(result.isConfirmedBy(new ConfirmationPolicy("ETHEREUM", 12))).isTrue();
  }

  @Test
  void shouldIgnoreALowerCountSharingTheLastEventAtAsStale() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(13);

    OnChainTransfer result =
        transfer.updateConfirmations(transfer.facts(), 12, OnChainTransferFixture.EVENT_AT);

    assertThat(result).isSameAs(transfer);
    assertThat(result.hasConflictingFacts()).isFalse();
  }

  @Test
  void shouldQuarantineConflictingFactsSharingTheLastEventAt() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(2);

    OnChainTransfer result =
        transfer.updateConfirmations(
            OnChainTransferFixture.withAmount(transfer.facts(), "99000000"),
            12,
            OnChainTransferFixture.EVENT_AT);

    assertThat(result.hasConflictingFacts()).isTrue();
    assertThat(result.confirmations()).isEqualTo(2);
  }

  @Test
  void shouldNeverReplaceConflictingOriginalFacts() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(2);
    TransferFacts conflictingFacts =
        OnChainTransferFixture.withAmount(transfer.facts(), "99000000");

    OnChainTransfer result =
        transfer.updateConfirmations(
            conflictingFacts, 12, OnChainTransferFixture.EVENT_AT.plusSeconds(1));

    assertThat(result.hasConflictingFacts()).isTrue();
    assertThat(result.facts()).isSameAs(transfer.facts());
    assertThat(transfer.hasConflictingFacts()).isFalse();
  }

  @Test
  void shouldKeepReorganizationTerminalDespiteLaterConfirmations() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    OnChainTransfer reorganized =
        transfer.reorganize(transfer.facts(), OnChainTransferFixture.EVENT_AT.plusSeconds(1));

    OnChainTransfer replay =
        reorganized.updateConfirmations(
            transfer.facts(), 1000, OnChainTransferFixture.EVENT_AT.plusSeconds(2));

    assertThat(replay).isSameAs(reorganized);
    assertThat(replay.isConfirmedBy(new ConfirmationPolicy("ETHEREUM", 12))).isFalse();
    assertThat(transfer.isReorganized()).isFalse();
  }

  @Test
  void shouldRegisterReorganizationBeforeDetectionAndIgnoreDuplicates() {
    TransferFacts facts = OnChainTransferFixture.facts();
    OnChainTransfer tombstone =
        OnChainTransfer.detected(facts, 0, OnChainTransferFixture.EVENT_AT)
            .reorganize(facts, OnChainTransferFixture.EVENT_AT);

    assertThat(tombstone.isReorganized()).isTrue();
    assertThat(tombstone.reorganize(facts, OnChainTransferFixture.EVENT_AT)).isSameAs(tombstone);
  }

  @Test
  void shouldAcceptAuthoritativeOlderReorganizationWithoutRegressingWatermark() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);

    OnChainTransfer result =
        transfer.reorganize(transfer.facts(), OnChainTransferFixture.EVENT_AT.minusSeconds(1));

    assertThat(result.isReorganized()).isTrue();
    assertThat(result.lastEventAt()).isEqualTo(transfer.lastEventAt());
  }

  @Test
  void shouldTreatMismatchedReorganizationAsConflictNotAuthoritativeRemoval() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);

    OnChainTransfer result =
        transfer.reorganize(
            OnChainTransferFixture.withAmount(transfer.facts(), "101000000"),
            OnChainTransferFixture.EVENT_AT.plusSeconds(1));

    assertThat(result.hasConflictingFacts()).isTrue();
    assertThat(result.isReorganized()).isFalse();
  }

  @Test
  void shouldRejectObservationsForAnotherIdentityWithoutChangingOriginal() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(2);
    TransferFacts other =
        OnChainTransferFixture.withIdentity(
            transfer.facts(), TransferIdentity.evm("ETHEREUM", "0x" + "b".repeat(64), 0));

    assertThatThrownBy(
            () ->
                transfer.updateConfirmations(
                    other, 12, OnChainTransferFixture.EVENT_AT.plusSeconds(1)))
        .isInstanceOf(DomainRuleViolation.class);
    assertThat(transfer.confirmations()).isEqualTo(2);
  }

  @Test
  void shouldRejectNegativeCountsAndEmissionBeforeOccurrence() {
    TransferFacts facts = OnChainTransferFixture.facts();

    assertThatThrownBy(() -> OnChainTransfer.detected(facts, -1, OnChainTransferFixture.EVENT_AT))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(() -> OnChainTransfer.detected(facts, 0, facts.occurredAt().minusNanos(1)))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void shouldDeduplicateIdenticalObservationsAndAdvanceMatchingWatermarks() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);

    assertThat(transfer.updateConfirmations(transfer.facts(), 12, transfer.lastEventAt()))
        .isSameAs(transfer);
    assertThat(
            transfer
                .updateConfirmations(transfer.facts(), 12, transfer.lastEventAt().plusSeconds(1))
                .lastEventAt())
        .isEqualTo(transfer.lastEventAt().plusSeconds(1));
  }
}
