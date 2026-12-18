package com.tumipay.model.payin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.fixture.AssetDeploymentFixture;
import com.tumipay.model.fixture.JournalEntryFixture;
import com.tumipay.model.fixture.OnChainTransferFixture;
import com.tumipay.model.fixture.PayInFixture;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferFacts;
import com.tumipay.model.transfer.TransferIdentity;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PayInLifecycleTest {

  @Test
  void creationEmitsOnlyInitialHistoryWithoutAccounting() {
    PayInChange change = PayIn.create(JournalEntryFixture.PAY_IN_ID, PayInFixture.terms());

    assertThat(change.before()).isEmpty();
    assertThat(change.payIn().state()).isEqualTo(PayInState.CREATED);
    assertThat(change.transitions())
        .singleElement()
        .satisfies(
            transition -> {
              assertThat(transition.sequence()).isEqualTo(1);
              assertThat(transition.previous()).isEmpty();
              assertThat(transition.financialEffect()).isEqualTo(FinancialEffect.NONE);
            });
    assertThat(change.journal()).isEmpty();
  }

  @Test
  void addressAttachmentIsImmutableAndReplaysWithoutHistory() {
    PayIn created = PayInFixture.created();
    PayInChange attached = created.attachAddress(PayInFixture.address(), PayInFixture.PROCESSED_AT);

    assertThat(created.state()).isEqualTo(PayInState.CREATED);
    assertThat(attached.payIn().state()).isEqualTo(PayInState.AWAITING_PAYMENT);
    assertThat(attached.payIn().sequence()).isEqualTo(2);
    assertThat(
            attached
                .payIn()
                .attachAddress(PayInFixture.address(), PayInFixture.PROCESSED_AT)
                .transitions())
        .isEmpty();
    DepositAddress foreign =
        new DepositAddress(
            JournalEntryFixture.PAY_IN_ID,
            "SIMULATED_CUSTODY",
            ChainAddress.evm("ETHEREUM", "0x" + "3".repeat(40)));
    assertThatThrownBy(() -> attached.payIn().attachAddress(foreign, PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void addressForAnotherOrderOrNetworkIsRejected() {
    DepositAddress foreign =
        new DepositAddress(
            UUID.fromString("77777777-7777-4777-8777-777777777777"),
            "SIMULATED_CUSTODY",
            OnChainTransferFixture.destination());
    DepositAddress wrongNetwork =
        new DepositAddress(
            JournalEntryFixture.PAY_IN_ID,
            "SIMULATED_CUSTODY",
            ChainAddress.evm("POLYGON", "0x" + "2".repeat(40)));

    assertThatThrownBy(
            () -> PayInFixture.created().attachAddress(foreign, PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(
            () -> PayInFixture.created().attachAddress(wrongNetwork, PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void lateAddressAttachmentNeverRevivesExpiredInstructions() {
    PayInChange atDeadline =
        PayInFixture.created().attachAddress(PayInFixture.address(), PayInFixture.EXPIRES_AT);
    PayIn expired = PayInFixture.created().expire(PayInFixture.EXPIRES_AT).payIn();
    PayInChange attached = expired.attachAddress(PayInFixture.address(), PayInFixture.EXPIRES_AT);

    assertThat(atDeadline.payIn().state()).isEqualTo(PayInState.EXPIRED);
    assertThat(atDeadline.transitions())
        .extracting(PayInTransition::state)
        .containsExactly(PayInState.EXPIRED);
    assertThat(attached.payIn().state()).isEqualTo(PayInState.EXPIRED);
    assertThat(attached.payIn().snapshot().depositAddress()).contains(PayInFixture.address());
    assertThat(attached.transitions()).isEmpty();
    assertThat(attached.changesSnapshot()).isTrue();
  }

  @Test
  void expiryIsExactAndIdempotent() {
    PayIn awaiting = PayInFixture.awaiting();

    assertThat(awaiting.expire(PayInFixture.EXPIRES_AT.minusNanos(1)).transitions()).isEmpty();
    PayInChange expired = awaiting.expire(PayInFixture.EXPIRES_AT);
    assertThat(expired.payIn().state()).isEqualTo(PayInState.EXPIRED);
    assertThat(expired.payIn().expire(PayInFixture.EXPIRES_AT.plusSeconds(1)).transitions())
        .isEmpty();
  }

  @Test
  void exactTransferWaitsForSnapshotThresholdAndNeverExpiresWhileDetected() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(11);
    PayInChange detected =
        PayInFixture.awaiting()
            .observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT);
    OnChainTransfer increased =
        transfer.updateConfirmations(transfer.facts(), 12, transfer.lastEventAt().plusSeconds(1));

    assertThat(detected.payIn().state()).isEqualTo(PayInState.DETECTED);
    assertThat(detected.journal()).isEmpty();
    assertThat(detected.payIn().expire(PayInFixture.EXPIRES_AT).transitions()).isEmpty();
    assertThat(
            detected
                .payIn()
                .observe(increased, PayInFixture.safety(increased), PayInFixture.EXPIRES_AT)
                .payIn()
                .state())
        .isEqualTo(PayInState.CONFIRMED);
  }

  @Test
  void thresholdCanArriveFirstAndDuplicateConfirmationAddsNoHistory() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    PayInChange confirmed =
        PayInFixture.awaiting()
            .observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT);

    assertThat(confirmed.transitions())
        .extracting(PayInTransition::state)
        .containsExactly(PayInState.CONFIRMED);
    assertThat(
            confirmed
                .payIn()
                .observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT)
                .transitions())
        .isEmpty();
  }

  @Test
  void pendingAcceptedObservationsAllowConfirmationButDeferAccounting() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    PayInChange deferred =
        PayInFixture.awaiting()
            .observe(
                transfer,
                PayInFixture.safety(transfer, PaymentSafety.Status.PENDING_OBSERVATIONS),
                PayInFixture.PROCESSED_AT);

    assertThat(deferred.payIn().state()).isEqualTo(PayInState.CONFIRMED);
    assertThat(deferred.journal()).isEmpty();
    PayInChange benignFold =
        deferred
            .payIn()
            .observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT);
    assertThat(benignFold.changesSnapshot()).isFalse();
    PayInChange settlement =
        benignFold
            .payIn()
            .recordSettlement(
                transfer,
                PayInFixture.safety(transfer),
                JournalEntryFixture.settlement(),
                PayInFixture.PROCESSED_AT);
    assertThat(benignFold.andThen(settlement).payIn().state()).isEqualTo(PayInState.SETTLED);
  }

  @Test
  void acceptedConflictQuarantinesWithoutAccounting() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    PayInChange held =
        PayInFixture.awaiting()
            .observe(
                transfer,
                PayInFixture.safety(transfer, PaymentSafety.Status.CONFLICTED),
                PayInFixture.PROCESSED_AT);

    assertThat(held.payIn().state()).isEqualTo(PayInState.ON_HOLD);
    assertThat(held.payIn().holdReasons()).containsExactly(HoldReason.CONFLICTING_TRANSFER_FACTS);
    assertThat(held.journal()).isEmpty();
  }

  @Test
  void delayedOnTimePaymentRemainsEligibleAfterExpiry() {
    PayIn expired = PayInFixture.awaiting().expire(PayInFixture.EXPIRES_AT).payIn();
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    PayInChange recovered =
        expired.observe(
            transfer, PayInFixture.safety(transfer), PayInFixture.EXPIRES_AT.plusSeconds(60));

    assertThat(recovered.payIn().state()).isEqualTo(PayInState.CONFIRMED);
  }

  @ParameterizedTest
  @CsvSource({"99000000,UNDERPAYMENT", "101000000,OVERPAYMENT"})
  void nonExactAmountsAreNeverPartiallyCredited(String amount, HoldReason reason) {
    TransferFacts facts = OnChainTransferFixture.withAmount(OnChainTransferFixture.facts(), amount);
    OnChainTransfer transfer = OnChainTransfer.detected(facts, 20, OnChainTransferFixture.EVENT_AT);
    PayInChange result =
        PayInFixture.awaiting()
            .observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT);

    assertThat(result.payIn().holdReasons()).isEqualTo(Set.of(reason));
    assertThat(result.journal()).isEmpty();
  }

  @Test
  void deadlineEqualityIsLateButCreationEqualityIsEligible() {
    OnChainTransfer late = PayInFixture.occurredAt(PayInFixture.EXPIRES_AT);
    OnChainTransfer earliest = PayInFixture.occurredAt(PayInFixture.CREATED_AT);

    assertThat(
            PayInFixture.awaiting()
                .observe(late, PayInFixture.safety(late), PayInFixture.EXPIRES_AT.plusSeconds(60))
                .payIn()
                .holdReasons())
        .isEqualTo(Set.of(HoldReason.LATE_PAYMENT));
    assertThat(
            PayInFixture.awaiting()
                .observe(earliest, PayInFixture.safety(earliest), PayInFixture.PROCESSED_AT)
                .payIn()
                .state())
        .isEqualTo(PayInState.CONFIRMED);
  }

  @Test
  void beforeCreationObservationIsQuarantined() {
    OnChainTransfer transfer = PayInFixture.occurredAt(PayInFixture.CREATED_AT.minusNanos(1));

    assertThat(
            PayInFixture.awaiting()
                .observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT)
                .payIn()
                .holdReasons())
        .isEqualTo(Set.of(HoldReason.BEFORE_CREATION));
  }

  @Test
  void wrongTokenAtOwnedAddressIsQuarantinedButForeignAddressIsRejected() {
    TransferFacts original = OnChainTransferFixture.facts();
    AssetDeployment deployment = AssetDeploymentFixture.ethereumUsdc();
    AssetDeployment wrongToken =
        new com.tumipay.model.asset.AssetDeployment(
            UUID.fromString("77777777-7777-4777-8777-777777777777"),
            "USDT",
            deployment.networkCode(),
            "synthetic-usdt",
            1,
            6,
            deployment.maximumAmount());
    TransferFacts facts =
        new TransferFacts(
            original.identity(),
            wrongToken,
            original.source(),
            original.destination(),
            original.amount(),
            original.blockNumber(),
            original.occurredAt());
    OnChainTransfer transfer = OnChainTransfer.detected(facts, 12, OnChainTransferFixture.EVENT_AT);
    TransferFacts foreignFacts =
        new TransferFacts(
            original.identity(),
            original.deployment(),
            original.source(),
            original.source(),
            original.amount(),
            original.blockNumber(),
            original.occurredAt());
    OnChainTransfer foreign =
        OnChainTransfer.detected(foreignFacts, 12, OnChainTransferFixture.EVENT_AT);

    assertThat(
            PayInFixture.awaiting()
                .observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT)
                .payIn()
                .holdReasons())
        .isEqualTo(Set.of(HoldReason.INVALID_ASSET_NETWORK));
    assertThatThrownBy(
            () ->
                PayInFixture.awaiting()
                    .observe(foreign, PayInFixture.safety(foreign), PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
  }

  @Test
  void distinctTransfersNeverAggregateAndHoldCannotBeReleasedByConfirmation() {
    OnChainTransfer first = OnChainTransferFixture.transfer(1);
    OnChainTransfer second = PayInFixture.additionalTransfer();
    PayIn detected =
        PayInFixture.awaiting()
            .observe(first, PayInFixture.safety(first), PayInFixture.PROCESSED_AT)
            .payIn();
    PayIn held =
        detected.observe(second, PayInFixture.safety(second), PayInFixture.PROCESSED_AT).payIn();

    assertThat(held.holdReasons()).isEqualTo(Set.of(HoldReason.MULTIPLE_TRANSFERS));
    assertThat(
            held.observe(
                    OnChainTransferFixture.transfer(12),
                    PayInFixture.safety(first),
                    PayInFixture.PROCESSED_AT)
                .payIn()
                .state())
        .isEqualTo(PayInState.ON_HOLD);
    assertThatThrownBy(() -> held.failPermanently(PayInFixture.PROCESSED_AT))
        .isInstanceOf(InvalidPayInTransition.class);
  }

  @Test
  void permanentFailureDoesNotSilentlyAcceptLaterMoney() {
    PayIn failed = PayInFixture.awaiting().failPermanently(PayInFixture.PROCESSED_AT).payIn();
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);

    assertThat(failed.state()).isEqualTo(PayInState.FAILED);
    assertThat(failed.failPermanently(PayInFixture.PROCESSED_AT).transitions()).isEmpty();
    assertThat(
            failed
                .observe(transfer, PayInFixture.safety(transfer), PayInFixture.PROCESSED_AT)
                .payIn()
                .holdReasons())
        .contains(HoldReason.PROCESSING_FAILED);
  }

  @Test
  void terminalSafetyNeverConfirmsAnUnfoldedReorg() {
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    PayInChange result =
        PayInFixture.awaiting()
            .observe(
                transfer,
                PayInFixture.safety(transfer, PaymentSafety.Status.REORGED),
                PayInFixture.PROCESSED_AT);

    assertThat(result.payIn().state()).isEqualTo(PayInState.AWAITING_PAYMENT);
    assertThat(result.transitions()).isEmpty();
  }

  @Test
  void backwardsProcessingTimeIsRejectedWithoutMutatingAggregate() {
    PayIn confirmed = PayInFixture.confirmed();

    assertThatThrownBy(() -> confirmed.expire(PayInFixture.CREATED_AT))
        .isInstanceOf(DomainRuleViolation.class);
    assertThat(confirmed.state()).isEqualTo(PayInState.CONFIRMED);
  }

  @Test
  void holdsOrderForAnObservationWhoseDeploymentCannotBeVerified() {
    PayInChange change =
        PayInFixture.awaiting()
            .holdUnverifiableObservation(
                OnChainTransferFixture.identity(), PayInFixture.PROCESSED_AT);

    assertThat(change.payIn().state()).isEqualTo(PayInState.ON_HOLD);
    assertThat(change.payIn().holdReasons()).containsExactly(HoldReason.INVALID_ASSET_NETWORK);
    assertThat(change.payIn().snapshot().candidate()).contains(OnChainTransferFixture.identity());
  }

  @Test
  void unverifiableObservationRequiresAnAssignedAddressOnTheOrderNetwork() {
    TransferIdentity polygon = TransferIdentity.evm("POLYGON", "0x" + "a".repeat(64), 0);

    assertThatThrownBy(
            () ->
                PayInFixture.created()
                    .holdUnverifiableObservation(
                        OnChainTransferFixture.identity(), PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
    assertThatThrownBy(
            () ->
                PayInFixture.awaiting()
                    .holdUnverifiableObservation(polygon, PayInFixture.PROCESSED_AT))
        .isInstanceOf(DomainRuleViolation.class);
  }
}
