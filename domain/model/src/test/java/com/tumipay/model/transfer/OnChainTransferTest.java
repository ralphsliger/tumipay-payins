package com.tumipay.model.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.asset.ConfirmationPolicy;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.fixture.OnChainTransferFixture;
import org.junit.jupiter.api.Test;

class OnChainTransferTest {

  @Test
  void shouldConfirmOnlyAtItsOwnNetworkThreshold() {
    var transfer = OnChainTransferFixture.transfer(11);
    var confirmed =
        transfer.updateConfirmations(
            transfer.facts(), 12, OnChainTransferFixture.EVENT_AT.plusSeconds(1));

    assertThat(transfer.isConfirmedBy(new ConfirmationPolicy("ETHEREUM", 12))).isFalse();
    assertThat(confirmed.isConfirmedBy(new ConfirmationPolicy("ETHEREUM", 12))).isTrue();
    assertThat(confirmed.isConfirmedBy(new ConfirmationPolicy("POLYGON", 1))).isFalse();
    assertThat(transfer.confirmations()).isEqualTo(11);
  }

  @Test
  void shouldIgnoreOlderMatchingDetectionAfterConfirmations() {
    var transfer = OnChainTransferFixture.transfer(12);

    var result =
        transfer.updateConfirmations(
            transfer.facts(), 0, OnChainTransferFixture.EVENT_AT.minusSeconds(1));

    assertThat(result).isSameAs(transfer);
    assertThat(result.hasConflictingFacts()).isFalse();
  }

  @Test
  void shouldQuarantineNewerUnexplainedConfirmationDecrease() {
    var transfer = OnChainTransferFixture.transfer(12);

    var result =
        transfer.updateConfirmations(
            transfer.facts(), 11, OnChainTransferFixture.EVENT_AT.plusSeconds(1));

    assertThat(result.hasConflictingFacts()).isTrue();
    assertThat(result.confirmations()).isEqualTo(12);
    assertThat(result.isConfirmedBy(new ConfirmationPolicy("ETHEREUM", 12))).isFalse();
  }

  @Test
  void shouldQuarantineEqualTimeIncompatibleCounts() {
    var transfer = OnChainTransferFixture.transfer(2);

    assertThat(
            transfer
                .updateConfirmations(transfer.facts(), 12, OnChainTransferFixture.EVENT_AT)
                .hasConflictingFacts())
        .isTrue();
  }

  @Test
  void shouldNeverReplaceConflictingOriginalFacts() {
    var transfer = OnChainTransferFixture.transfer(2);
    var conflictingFacts = OnChainTransferFixture.withAmount(transfer.facts(), "99000000");

    var result =
        transfer.updateConfirmations(
            conflictingFacts, 12, OnChainTransferFixture.EVENT_AT.plusSeconds(1));

    assertThat(result.hasConflictingFacts()).isTrue();
    assertThat(result.facts()).isSameAs(transfer.facts());
    assertThat(transfer.hasConflictingFacts()).isFalse();
  }

  @Test
  void shouldKeepReorganizationTerminalDespiteLaterConfirmations() {
    var transfer = OnChainTransferFixture.transfer(12);
    var reorganized =
        transfer.reorganize(transfer.facts(), OnChainTransferFixture.EVENT_AT.plusSeconds(1));

    var replay =
        reorganized.updateConfirmations(
            transfer.facts(), 1000, OnChainTransferFixture.EVENT_AT.plusSeconds(2));

    assertThat(replay).isSameAs(reorganized);
    assertThat(replay.isConfirmedBy(new ConfirmationPolicy("ETHEREUM", 12))).isFalse();
    assertThat(transfer.isReorganized()).isFalse();
  }

  @Test
  void shouldRegisterReorganizationBeforeDetectionAndIgnoreDuplicates() {
    var facts = OnChainTransferFixture.facts();
    var tombstone =
        OnChainTransfer.detected(facts, 0, OnChainTransferFixture.EVENT_AT)
            .reorganize(facts, OnChainTransferFixture.EVENT_AT);

    assertThat(tombstone.isReorganized()).isTrue();
    assertThat(tombstone.reorganize(facts, OnChainTransferFixture.EVENT_AT)).isSameAs(tombstone);
  }

  @Test
  void shouldAcceptAuthoritativeOlderReorganizationWithoutRegressingWatermark() {
    var transfer = OnChainTransferFixture.transfer(12);

    var result =
        transfer.reorganize(transfer.facts(), OnChainTransferFixture.EVENT_AT.minusSeconds(1));

    assertThat(result.isReorganized()).isTrue();
    assertThat(result.lastEventAt()).isEqualTo(transfer.lastEventAt());
  }

  @Test
  void shouldTreatMismatchedReorganizationAsConflictNotAuthoritativeRemoval() {
    var transfer = OnChainTransferFixture.transfer(12);

    var result =
        transfer.reorganize(
            OnChainTransferFixture.withAmount(transfer.facts(), "101000000"),
            OnChainTransferFixture.EVENT_AT.plusSeconds(1));

    assertThat(result.hasConflictingFacts()).isTrue();
    assertThat(result.isReorganized()).isFalse();
  }

  @Test
  void shouldRejectObservationsForAnotherIdentityWithoutChangingOriginal() {
    var transfer = OnChainTransferFixture.transfer(2);
    var other =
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
    var facts = OnChainTransferFixture.facts();

    assertThatThrownBy(() -> OnChainTransfer.detected(facts, -1, OnChainTransferFixture.EVENT_AT))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(() -> OnChainTransfer.detected(facts, 0, facts.occurredAt().minusNanos(1)))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void shouldDeduplicateIdenticalObservationsAndAdvanceMatchingWatermarks() {
    var transfer = OnChainTransferFixture.transfer(12);

    assertThat(transfer.updateConfirmations(transfer.facts(), 12, transfer.lastEventAt()))
        .isSameAs(transfer);
    assertThat(
            transfer
                .updateConfirmations(transfer.facts(), 12, transfer.lastEventAt().plusSeconds(1))
                .lastEventAt())
        .isEqualTo(transfer.lastEventAt().plusSeconds(1));
  }
}
