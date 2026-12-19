package com.tumipay.model.payin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.fixture.AssetDeploymentFixture;
import com.tumipay.model.fixture.JournalEntryFixture;
import com.tumipay.model.fixture.OnChainTransferFixture;
import com.tumipay.model.fixture.PayInFixture;
import com.tumipay.model.ledger.JournalEntry;
import com.tumipay.model.ledger.LedgerInvariantViolation;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferIdentity;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class PayInSnapshotTest {

  @Test
  void restoredAddressMustBelongToThePayment() {
    DepositAddress foreignAddress =
        new DepositAddress(
            UUID.fromString("77777777-7777-4777-8777-777777777777"),
            "SIMULATED_CUSTODY",
            OnChainTransferFixture.destination());

    assertThatThrownBy(
            () ->
                new PayInSnapshot(
                    JournalEntryFixture.PAY_IN_ID,
                    PayInFixture.terms(),
                    PayInState.AWAITING_PAYMENT,
                    Set.of(),
                    Optional.of(foreignAddress),
                    Optional.empty(),
                    Optional.empty(),
                    2,
                    PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class)
        .hasMessage("Deposit address does not belong to the payment");
  }

  @Test
  void restoredCandidateMustBelongToTheAssignedNetwork() {
    TransferIdentity foreignCandidate = TransferIdentity.evm("POLYGON", "0x" + "a".repeat(64), 0);

    assertThatThrownBy(
            () ->
                new PayInSnapshot(
                    JournalEntryFixture.PAY_IN_ID,
                    PayInFixture.terms(),
                    PayInState.DETECTED,
                    Set.of(),
                    Optional.of(PayInFixture.address()),
                    Optional.of(foreignCandidate),
                    Optional.empty(),
                    3,
                    PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class)
        .hasMessage("Candidate requires the assigned payment network/address");
  }

  @ParameterizedTest
  @EnumSource(
      value = PayInState.class,
      names = {"CREATED", "AWAITING_PAYMENT", "EXPIRED"})
  void unpaidSnapshotCannotRetainAnActiveCandidate(PayInState state) {
    assertThatThrownBy(
            () ->
                new PayInSnapshot(
                    JournalEntryFixture.PAY_IN_ID,
                    PayInFixture.terms(),
                    state,
                    Set.of(),
                    Optional.of(PayInFixture.address()),
                    Optional.of(OnChainTransferFixture.identity()),
                    Optional.empty(),
                    3,
                    PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class)
        .hasMessage("Unpaid state cannot retain an active candidate");
  }

  @ParameterizedTest
  @CsvSource({"0,false", "1,true", "1440,true", "1441,false"})
  void termsValidateOriginalExpiryBounds(int minutes, boolean valid) {
    if (valid) {
      assertThat(terms("client-order", minutes).expiresAt())
          .isEqualTo(PayInFixture.CREATED_AT.plusSeconds(minutes * 60L));
    } else {
      assertThatThrownBy(() -> terms("client-order", minutes))
          .isInstanceOf(DomainRuleViolation.class);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " ", "\t"})
  void blankClientIdentityIsNotAValidBusinessReference(String clientOrderId) {
    assertThatThrownBy(() -> terms(clientOrderId, 30)).isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void clientIdentityIsBoundedAndPreservedRatherThanTrimmed() {
    assertThat(terms(" preserved ", 30).clientOrderId()).isEqualTo(" preserved ");
    assertThatThrownBy(() -> terms("x".repeat(129), 30)).isInstanceOf(DomainRuleViolation.class);
  }

  @ParameterizedTest
  @EnumSource(
      value = PayInState.class,
      names = {"AWAITING_PAYMENT", "DETECTED", "CONFIRMED", "SETTLED"})
  void allocatedStatesCannotBeRehydratedWithoutAddress(PayInState state) {
    assertThatThrownBy(
            () ->
                new PayInSnapshot(
                    JournalEntryFixture.PAY_IN_ID,
                    PayInFixture.terms(),
                    state,
                    Set.of(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    3,
                    PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @ParameterizedTest
  @EnumSource(
      value = PayInState.class,
      names = {"DETECTED", "CONFIRMED", "SETTLED"})
  void observedStatesCannotBeRehydratedWithoutCandidate(PayInState state) {
    assertThatThrownBy(
            () ->
                new PayInSnapshot(
                    JournalEntryFixture.PAY_IN_ID,
                    PayInFixture.terms(),
                    state,
                    Set.of(),
                    Optional.of(PayInFixture.address()),
                    Optional.empty(),
                    Optional.empty(),
                    3,
                    PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void holdStateAndReasonsMustAgreeAndHistoryMustBePositive() {
    for (long sequence : List.of(-1L, 0L)) {
      assertThatThrownBy(
              () ->
                  new PayInSnapshot(
                      JournalEntryFixture.PAY_IN_ID,
                      PayInFixture.terms(),
                      PayInState.EXPIRED,
                      Set.of(),
                      Optional.empty(),
                      Optional.empty(),
                      Optional.empty(),
                      sequence,
                      PayInFixture.PROCESSED_AT))
          .isInstanceOf(DomainRuleViolation.class);
    }
    assertThatThrownBy(
            () ->
                new PayInSnapshot(
                    JournalEntryFixture.PAY_IN_ID,
                    PayInFixture.terms(),
                    PayInState.ON_HOLD,
                    Set.of(),
                    Optional.of(PayInFixture.address()),
                    Optional.empty(),
                    Optional.empty(),
                    3,
                    PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(
            () ->
                new PayInSnapshot(
                    JournalEntryFixture.PAY_IN_ID,
                    PayInFixture.terms(),
                    PayInState.EXPIRED,
                    Set.of(HoldReason.LATE_PAYMENT),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    3,
                    PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void createdSnapshotCannotContainLaterSequenceOrAddress() {
    assertThatThrownBy(
            () ->
                new PayInSnapshot(
                    JournalEntryFixture.PAY_IN_ID,
                    PayInFixture.terms(),
                    PayInState.CREATED,
                    Set.of(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    2,
                    PayInFixture.CREATED_AT))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(
            () ->
                new PayInSnapshot(
                    JournalEntryFixture.PAY_IN_ID,
                    PayInFixture.terms(),
                    PayInState.CREATED,
                    Set.of(),
                    Optional.of(PayInFixture.address()),
                    Optional.empty(),
                    Optional.empty(),
                    1,
                    PayInFixture.CREATED_AT))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void snapshotCannotPredateCreationOrForgetItsSettlement() {
    assertThatThrownBy(
            () ->
                new PayInSnapshot(
                    JournalEntryFixture.PAY_IN_ID,
                    PayInFixture.terms(),
                    PayInState.EXPIRED,
                    Set.of(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    3,
                    PayInFixture.CREATED_AT.minusNanos(1)))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(
            () ->
                new PayInSnapshot(
                    JournalEntryFixture.PAY_IN_ID,
                    PayInFixture.terms(),
                    PayInState.SETTLED,
                    Set.of(),
                    Optional.of(PayInFixture.address()),
                    Optional.of(OnChainTransferFixture.identity()),
                    Optional.empty(),
                    4,
                    PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void settledSnapshotCannotPointAtReversedOrForeignCandidate() {
    PayInSnapshot settled = PayInFixture.settled().snapshot();
    SettlementReference reversed =
        settled.settlement().orElseThrow().reversedBy(JournalEntryFixture.REVERSAL_ID);
    assertThatThrownBy(
            () ->
                new PayInSnapshot(
                    settled.id(),
                    settled.terms(),
                    settled.state(),
                    Set.of(),
                    settled.depositAddress(),
                    settled.candidate(),
                    Optional.of(reversed),
                    settled.sequence(),
                    settled.changedAt()))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(
            () ->
                new PayInSnapshot(
                    settled.id(),
                    settled.terms(),
                    settled.state(),
                    Set.of(),
                    settled.depositAddress(),
                    Optional.of(PayInFixture.additionalTransfer().facts().identity()),
                    settled.settlement(),
                    settled.sequence(),
                    settled.changedAt()))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void restorationRejectsWrongJournalIdentityAndUnreferencedExtraEntry() {
    JournalEntry original = JournalEntryFixture.settlement();
    JournalEntry alien =
        com.tumipay.model.ledger.JournalEntry.settlement(
            UUID.fromString("77777777-7777-4777-8777-777777777777"),
            original.payInId(),
            original.transfer(),
            original.amount(),
            original.postings(),
            original.recordedAt());
    assertThatThrownBy(
            () ->
                PayIn.restore(
                    PayInFixture.settled().snapshot(), Optional.of(alien), Optional.empty()))
        .isInstanceOf(LedgerInvariantViolation.class);
    assertThatThrownBy(
            () ->
                PayIn.restore(
                    PayInFixture.awaiting().snapshot(), Optional.of(original), Optional.empty()))
        .isInstanceOf(LedgerInvariantViolation.class);
  }

  @Test
  void settlementReferenceCannotReverseItselfOrBeReversedTwice() {
    SettlementReference reference =
        new SettlementReference(
            JournalEntryFixture.ENTRY_ID, OnChainTransferFixture.identity(), Optional.empty());
    assertThatThrownBy(() -> reference.reversedBy(JournalEntryFixture.ENTRY_ID))
        .isInstanceOf(DomainRuleViolation.class);
    SettlementReference reversed = reference.reversedBy(JournalEntryFixture.REVERSAL_ID);
    assertThatThrownBy(() -> reversed.reversedBy(JournalEntryFixture.REVERSAL_ID))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void historyOverflowFailsClosedWithoutWrappingOrMutatingOrder() {
    PayInSnapshot original = PayInFixture.confirmed().snapshot();
    PayIn exhausted =
        PayIn.restore(
            new PayInSnapshot(
                original.id(),
                original.terms(),
                original.state(),
                original.holdReasons(),
                original.depositAddress(),
                original.candidate(),
                original.settlement(),
                Long.MAX_VALUE,
                original.changedAt()),
            Optional.empty(),
            Optional.empty());
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    assertThatThrownBy(
            () ->
                exhausted.recordSettlement(
                    transfer,
                    PayInFixture.safety(transfer),
                    JournalEntryFixture.settlement(),
                    PayInFixture.PROCESSED_AT))
        .isInstanceOf(ArithmeticException.class);
    assertThat(exhausted.sequence()).isEqualTo(Long.MAX_VALUE);
    assertThat(exhausted.snapshot().settlement()).isEmpty();
  }

  private static PayInTerms terms(String clientOrderId, int minutes) {
    Instant createdAt = PayInFixture.CREATED_AT;
    return new PayInTerms(
        JournalEntryFixture.MERCHANT_ID,
        clientOrderId,
        AssetDeploymentFixture.supportedEthereumUsdc(),
        OnChainTransferFixture.facts().amount(),
        createdAt,
        createdAt.plusSeconds(minutes * 60L));
  }
}
