package com.tumipay.usecase.processcustodyevents;

import static com.tumipay.usecase.fixture.CustodyEventFixture.OCCURRED_AT;
import static com.tumipay.usecase.fixture.CustodyEventFixture.PROCESSED_AT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.CustodyEventType;
import com.tumipay.model.custodyevent.EventDisposition;
import com.tumipay.model.custodyevent.EventFold;
import com.tumipay.model.custodyevent.EventLease;
import com.tumipay.model.custodyevent.FoldOutcome;
import com.tumipay.model.custodyevent.TransferGuard;
import com.tumipay.model.custodyevent.gateways.CustodyEventWork;
import com.tumipay.model.exception.DomainRuleViolation;
import com.tumipay.model.ledger.EntryKind;
import com.tumipay.model.ledger.JournalEntry;
import com.tumipay.model.ledger.LedgerInvariantViolation;
import com.tumipay.model.ledger.LedgerPosting;
import com.tumipay.model.ledger.PostingSide;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.payin.HoldReason;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.payin.PayInState;
import com.tumipay.model.payin.PayInTransition;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.usecase.fixture.CustodyEventFixture;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ProcessCustodyEventsUseCaseTest {

  private static final Instant FIRST_SEEN = OCCURRED_AT.plusSeconds(30);
  private static final Instant LATER = OCCURRED_AT.plusSeconds(300);
  private static final UUID SETTLEMENT_ID = UUID.fromString("66666666-6666-4666-8666-666666666661");
  private static final UUID REVERSAL_ID = UUID.fromString("66666666-6666-4666-8666-666666666662");

  @Mock private CustodyEventWork work;
  @Captor private ArgumentCaptor<Function<EventFold, FoldOutcome>> decision;

  private ProcessCustodyEventsUseCase useCase;

  @BeforeEach
  void createUseCase() {
    Deque<UUID> entryIds = new ArrayDeque<>(List.of(SETTLEMENT_ID, REVERSAL_ID));
    useCase =
        new ProcessCustodyEventsUseCase(
            work, Clock.fixed(PROCESSED_AT, ZoneOffset.UTC), 20, 8, entryIds::removeFirst);
  }

  @Test
  void foldsEachClaimedLeaseAfterExhaustingAbandonedWork() {
    EventLease first =
        new EventLease(CustodyEventFixture.RECEIPT_ID, CustodyEventFixture.LEASE_TOKEN, 1);
    when(work.claimDue(20)).thenReturn(List.of(first));

    int processed = useCase.processDue();

    assertThat(processed).isEqualTo(1);
    InOrder order = inOrder(work);
    order.verify(work).exhaustAbandoned();
    order.verify(work).claimDue(20);
    order.verify(work).fold(eq(first), decision.capture());
    order.verifyNoMoreInteractions();
  }

  @Test
  void reschedulesAnObservationThatViolatesDomainRules() {
    EventLease lease =
        new EventLease(CustodyEventFixture.RECEIPT_ID, CustodyEventFixture.LEASE_TOKEN, 2);
    when(work.claimDue(20)).thenReturn(List.of(lease));
    doThrow(new DomainRuleViolation("rejected")).when(work).fold(eq(lease), decision.capture());

    useCase.processDue();

    verify(work).reschedule(lease, "DOMAIN_RULE_VIOLATION");
  }

  @Test
  void quarantinesObservationOnUnregisteredNetwork() {
    CustodyEvent event = detected(1, FIRST_SEEN);
    EventFold fold =
        new EventFold(
            lease(1),
            event,
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            false);

    FoldOutcome outcome = useCase.decide(fold);

    assertThat(outcome).isEqualTo(FoldOutcome.without(EventDisposition.INVALID_DEPLOYMENT));
  }

  @Test
  void retriesUnknownAddressUntilTheAttemptLimitThenQuarantines() {
    CustodyEvent event = detected(1, FIRST_SEEN);
    TransferGuard guard = CustodyEventFixture.guard(event, false, false);

    FoldOutcome retry = useCase.decide(unowned(event, guard, 7));
    FoldOutcome last = useCase.decide(unowned(event, guard, 8));

    assertThat(retry.disposition()).isEqualTo(EventDisposition.AWAITING_ADDRESS);
    assertThat(last.disposition()).isEqualTo(EventDisposition.UNKNOWN_ADDRESS);
    assertThat(last.change()).isEmpty();
  }

  @Test
  void holdsOwnerOfAnObservationWithUnresolvedDeployment() {
    CustodyEvent event = detected(12, FIRST_SEEN);
    TransferGuard guard = new TransferGuard(event.identity(), Optional.empty(), false, false);
    EventFold fold =
        new EventFold(
            lease(1),
            event,
            Optional.empty(),
            Optional.of(guard),
            Optional.of(CustodyEventFixture.awaiting()),
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            false);

    FoldOutcome outcome = useCase.decide(fold);

    assertThat(outcome.disposition()).isEqualTo(EventDisposition.INVALID_DEPLOYMENT);
    assertThat(outcome.projection()).isEmpty();
    assertHeld(outcome, HoldReason.INVALID_ASSET_NETWORK);
  }

  @Test
  void detectsTransferBelowTheConfirmationThreshold() {
    CustodyEvent event = detected(3, FIRST_SEEN);

    FoldOutcome outcome =
        useCase.decide(owned(event, CustodyEventFixture.guard(event, false, false)));

    assertThat(outcome.disposition()).isEqualTo(EventDisposition.APPLIED);
    assertThat(outcome.projection().orElseThrow().confirmations()).isEqualTo(3);
    assertThat(stateOf(outcome)).isEqualTo(PayInState.DETECTED);
  }

  @Test
  void settlesTransferThatReachesTheNetworkThresholdWithBalancedPostings() {
    CustodyEvent detection = detected(3, FIRST_SEEN);

    FoldOutcome outcome = confirm(detection, false);

    assertThat(outcome.projection().orElseThrow().confirmations()).isEqualTo(12);
    assertThat(stateOf(outcome)).isEqualTo(PayInState.SETTLED);
    assertThat(outcome.change().orElseThrow().transitions())
        .extracting(PayInTransition::state)
        .containsExactly(PayInState.CONFIRMED, PayInState.SETTLED);
    JournalEntry entry = outcome.change().orElseThrow().journal().orElseThrow();
    assertThat(entry.id()).isEqualTo(SETTLEMENT_ID);
    assertThat(entry.kind()).isEqualTo(EntryKind.SETTLEMENT);
    assertThat(entry.amount()).isEqualTo(MinorUnits.parse("100000000"));
    assertThat(entry.postings())
        .containsExactly(
            new LedgerPosting(
                CustodyEventFixture.accounts().custody(),
                PostingSide.DEBIT,
                MinorUnits.parse("100000000")),
            new LedgerPosting(
                CustodyEventFixture.accounts().liability(),
                PostingSide.CREDIT,
                MinorUnits.parse("100000000")));
  }

  @Test
  void confirmationSharingTheDetectionEventAtSettlesWithoutQuarantine() {
    CustodyEvent detection = detected(3, FIRST_SEEN);

    FoldOutcome outcome =
        useCase.decide(
            CustodyEventFixture.fold(
                updated(12, FIRST_SEEN),
                CustodyEventFixture.guard(detection, false, false),
                Optional.of(detectedOwner(detection)),
                Optional.of(projectionOf(detection)),
                Optional.empty(),
                false));

    assertThat(outcome.projection().orElseThrow().confirmations()).isEqualTo(12);
    assertThat(outcome.projection().orElseThrow().hasConflictingFacts()).isFalse();
    assertThat(stateOf(outcome)).isEqualTo(PayInState.SETTLED);
    assertThat(outcome.change().orElseThrow().journal().orElseThrow().kind())
        .isEqualTo(EntryKind.SETTLEMENT);
  }

  @Test
  void unresolvedObservationsConfirmWithoutSettling() {
    FoldOutcome outcome = confirm(detected(3, FIRST_SEEN), true);

    assertThat(stateOf(outcome)).isEqualTo(PayInState.CONFIRMED);
    assertThat(outcome.change().orElseThrow().journal()).isEmpty();
  }

  @Test
  void confirmedOrderSettlesWhenTheLastUnresolvedObservationFolds() {
    CustodyEvent detection = detected(3, FIRST_SEEN);
    FoldOutcome deferred = confirm(detection, true);

    FoldOutcome outcome =
        useCase.decide(
            CustodyEventFixture.fold(
                detection,
                CustodyEventFixture.guard(detection, false, false),
                Optional.of(deferred.change().orElseThrow().payIn()),
                deferred.projection(),
                Optional.empty(),
                false));

    assertThat(stateOf(outcome)).isEqualTo(PayInState.SETTLED);
    assertThat(outcome.change().orElseThrow().transitions())
        .extracting(PayInTransition::state)
        .containsExactly(PayInState.SETTLED);
  }

  @Test
  void reorganizationOfTheCreditedTransferAppendsTheExactReversal() {
    CustodyEvent detection = detected(3, FIRST_SEEN);
    FoldOutcome settled = confirm(detection, false);
    JournalEntry settlement = settled.change().orElseThrow().journal().orElseThrow();
    CustodyEvent reorg = event(CustodyEventType.TRANSFER_REORGED, 12, LATER.plusSeconds(60));

    FoldOutcome outcome =
        useCase.decide(
            CustodyEventFixture.fold(
                reorg,
                CustodyEventFixture.guard(detection, true, false),
                Optional.of(settled.change().orElseThrow().payIn()),
                settled.projection(),
                Optional.of(settlement),
                false));

    JournalEntry reversal = outcome.change().orElseThrow().journal().orElseThrow();
    assertThat(reversal.id()).isEqualTo(REVERSAL_ID);
    assertThat(reversal.isExactReversalOf(settlement)).isTrue();
    assertThat(stateOf(outcome)).isEqualTo(PayInState.ON_HOLD);
    assertHeld(outcome, HoldReason.REORGANIZED);
  }

  @Test
  void reorganizationOfACreditedTransferWithoutItsSettlementEntryIsRejected() {
    CustodyEvent detection = detected(3, FIRST_SEEN);
    FoldOutcome settled = confirm(detection, false);
    CustodyEvent reorg = event(CustodyEventType.TRANSFER_REORGED, 12, LATER.plusSeconds(60));
    EventFold withoutSettlement =
        CustodyEventFixture.fold(
            reorg,
            CustodyEventFixture.guard(detection, true, false),
            Optional.of(settled.change().orElseThrow().payIn()),
            settled.projection(),
            Optional.empty(),
            false);

    assertThatThrownBy(() -> useCase.decide(withoutSettlement))
        .isInstanceOf(LedgerInvariantViolation.class)
        .hasMessage("Credited order requires its settlement entry");
  }

  @Test
  void eligibleSettlementWithoutProvisionedAccountsIsRejected() {
    CustodyEvent detection = detected(3, FIRST_SEEN);
    EventFold eligible =
        CustodyEventFixture.fold(
            updated(12, LATER),
            CustodyEventFixture.guard(detection, false, false),
            Optional.of(detectedOwner(detection)),
            Optional.of(projectionOf(detection)),
            Optional.empty(),
            false);
    EventFold withoutAccounts =
        new EventFold(
            eligible.lease(),
            eligible.event(),
            eligible.deployment(),
            eligible.guard(),
            eligible.owner(),
            eligible.projection(),
            Optional.empty(),
            eligible.settlement(),
            eligible.otherObservationsUnresolved());

    assertThatThrownBy(() -> useCase.decide(withoutAccounts))
        .isInstanceOf(LedgerInvariantViolation.class)
        .hasMessage("Settlement requires provisioned accounts");
  }

  @Test
  void repeatedReorganizationAfterReversalPostsNothing() {
    CustodyEvent detection = detected(3, FIRST_SEEN);
    FoldOutcome settled = confirm(detection, false);
    JournalEntry settlement = settled.change().orElseThrow().journal().orElseThrow();
    CustodyEvent reorg = event(CustodyEventType.TRANSFER_REORGED, 12, LATER.plusSeconds(60));
    FoldOutcome reversed =
        useCase.decide(
            CustodyEventFixture.fold(
                reorg,
                CustodyEventFixture.guard(detection, true, false),
                Optional.of(settled.change().orElseThrow().payIn()),
                settled.projection(),
                Optional.of(settlement),
                false));

    FoldOutcome repeated =
        useCase.decide(
            CustodyEventFixture.fold(
                reorg,
                CustodyEventFixture.guard(detection, true, false),
                Optional.of(reversed.change().orElseThrow().payIn()),
                reversed.projection(),
                Optional.of(settlement),
                false));

    assertThat(repeated.change().orElseThrow().transitions()).isEmpty();
    assertThat(repeated.change().orElseThrow().journal()).isEmpty();
  }

  @Test
  void reschedulesAnObservationThatViolatesLedgerInvariants() {
    EventLease lease =
        new EventLease(CustodyEventFixture.RECEIPT_ID, CustodyEventFixture.LEASE_TOKEN, 2);
    when(work.claimDue(20)).thenReturn(List.of(lease));
    doThrow(new LedgerInvariantViolation("rejected"))
        .when(work)
        .fold(eq(lease), decision.capture());

    useCase.processDue();

    verify(work).reschedule(lease, "LEDGER_INVARIANT_VIOLATION");
  }

  @Test
  void olderDetectionAfterConfirmationsNeitherRegressesNorQuarantines() {
    CustodyEvent confirmation = updated(12, LATER);
    PayIn confirmed =
        useCase
            .decide(
                CustodyEventFixture.fold(
                    confirmation,
                    CustodyEventFixture.guard(confirmation, false, false),
                    Optional.of(CustodyEventFixture.awaiting()),
                    Optional.empty(),
                    Optional.empty(),
                    true))
            .change()
            .orElseThrow()
            .payIn();
    CustodyEvent olderDetection = detected(1, FIRST_SEEN);

    FoldOutcome outcome =
        useCase.decide(
            CustodyEventFixture.fold(
                olderDetection,
                CustodyEventFixture.guard(confirmation, false, false),
                Optional.of(confirmed),
                Optional.of(projectionOf(confirmation)),
                Optional.empty(),
                true));

    assertThat(outcome.projection().orElseThrow().confirmations()).isEqualTo(12);
    assertThat(outcome.change().orElseThrow().transitions()).isEmpty();
    assertThat(stateOf(outcome)).isEqualTo(PayInState.CONFIRMED);
  }

  @Test
  void reorganizationBeforeDetectionLeavesTerminalTombstoneWithoutPaymentProgress() {
    CustodyEvent reorg = event(CustodyEventType.TRANSFER_REORGED, 0, FIRST_SEEN);

    FoldOutcome tombstone =
        useCase.decide(owned(reorg, CustodyEventFixture.guard(reorg, true, false)));
    CustodyEvent lateConfirmation = updated(64, LATER);
    FoldOutcome afterwards =
        useCase.decide(
            CustodyEventFixture.fold(
                lateConfirmation,
                CustodyEventFixture.guard(reorg, true, false),
                Optional.of(tombstone.change().orElseThrow().payIn()),
                tombstone.projection()));

    assertThat(tombstone.projection().orElseThrow().isReorganized()).isTrue();
    assertThat(stateOf(tombstone)).isEqualTo(PayInState.AWAITING_PAYMENT);
    assertThat(afterwards.projection().orElseThrow().isReorganized()).isTrue();
    assertThat(stateOf(afterwards)).isEqualTo(PayInState.AWAITING_PAYMENT);
  }

  @Test
  void acceptedReorganizationBlocksConfirmationProcessedBeforeIt() {
    CustodyEvent confirmation = updated(12, FIRST_SEEN);

    FoldOutcome outcome =
        useCase.decide(owned(confirmation, CustodyEventFixture.guard(confirmation, true, false)));

    assertThat(outcome.projection().orElseThrow().isReorganized()).isFalse();
    assertThat(stateOf(outcome)).isEqualTo(PayInState.AWAITING_PAYMENT);
  }

  @Test
  void uncreditedReorganizationReturnsDetectedOrderToAwaitingPayment() {
    CustodyEvent detection = detected(3, FIRST_SEEN);
    CustodyEvent reorg = event(CustodyEventType.TRANSFER_REORGED, 3, LATER);

    FoldOutcome outcome =
        useCase.decide(
            CustodyEventFixture.fold(
                reorg,
                CustodyEventFixture.guard(detection, true, false),
                Optional.of(detectedOwner(detection)),
                Optional.of(projectionOf(detection))));

    assertThat(outcome.projection().orElseThrow().isReorganized()).isTrue();
    assertThat(stateOf(outcome)).isEqualTo(PayInState.AWAITING_PAYMENT);
  }

  @Test
  void conflictingImmutableFactsHoldTheOriginalOwner() {
    CustodyEvent original = detected(3, FIRST_SEEN);
    CustodyEvent changedAmount =
        CustodyEventFixture.event(
            CustodyEventType.CONFIRMATIONS_UPDATED, original.identity(), "90000000", 12, LATER);

    FoldOutcome outcome =
        useCase.decide(
            CustodyEventFixture.fold(
                changedAmount,
                CustodyEventFixture.guard(original, false, true),
                Optional.of(detectedOwner(original)),
                Optional.of(projectionOf(original))));

    assertThat(outcome.projection().orElseThrow().hasConflictingFacts()).isTrue();
    assertThat(outcome.projection().orElseThrow().facts().amount().asString())
        .isEqualTo("100000000");
    assertHeld(outcome, HoldReason.CONFLICTING_TRANSFER_FACTS);
  }

  @Test
  void conflictingObservationProcessedFirstStillProjectsOriginalFacts() {
    CustodyEvent original = detected(3, FIRST_SEEN);
    CustodyEvent changedAmount =
        CustodyEventFixture.event(
            CustodyEventType.TRANSFER_DETECTED, original.identity(), "90000000", 12, LATER);

    FoldOutcome outcome =
        useCase.decide(owned(changedAmount, CustodyEventFixture.guard(original, false, true)));

    assertThat(outcome.projection().orElseThrow().facts().amount().asString())
        .isEqualTo("100000000");
    assertHeld(outcome, HoldReason.CONFLICTING_TRANSFER_FACTS);
  }

  @Test
  void underpaymentIsHeldWithoutConfirmation() {
    CustodyEvent underpaid =
        CustodyEventFixture.event(
            CustodyEventType.TRANSFER_DETECTED,
            CustodyEventFixture.identity(),
            "99999999",
            12,
            FIRST_SEEN);

    FoldOutcome outcome =
        useCase.decide(owned(underpaid, CustodyEventFixture.guard(underpaid, false, false)));

    assertHeld(outcome, HoldReason.UNDERPAYMENT);
  }

  @Test
  void secondTransferToTheSameAddressHoldsInsteadOfAggregating() {
    CustodyEvent first = detected(3, FIRST_SEEN);
    TransferIdentity otherIdentity = TransferIdentity.evm("ETHEREUM", "0x" + "b".repeat(64), 1);
    CustodyEvent second =
        CustodyEventFixture.event(
            CustodyEventType.TRANSFER_DETECTED, otherIdentity, "100000000", 12, LATER);

    FoldOutcome outcome =
        useCase.decide(
            CustodyEventFixture.fold(
                second,
                CustodyEventFixture.guard(second, false, false),
                Optional.of(detectedOwner(first)),
                Optional.empty()));

    assertHeld(outcome, HoldReason.MULTIPLE_TRANSFERS);
  }

  private void assertHeld(FoldOutcome outcome, HoldReason reason) {
    assertThat(stateOf(outcome)).isEqualTo(PayInState.ON_HOLD);
    assertThat(outcome.change().orElseThrow().payIn().holdReasons()).isEqualTo(Set.of(reason));
  }

  private PayIn detectedOwner(CustodyEvent detection) {
    return useCase
        .decide(owned(detection, CustodyEventFixture.guard(detection, false, false)))
        .change()
        .orElseThrow()
        .payIn();
  }

  private FoldOutcome confirm(CustodyEvent detection, boolean otherObservationsUnresolved) {
    return useCase.decide(
        CustodyEventFixture.fold(
            updated(12, LATER),
            CustodyEventFixture.guard(detection, false, false),
            Optional.of(detectedOwner(detection)),
            Optional.of(projectionOf(detection)),
            Optional.empty(),
            otherObservationsUnresolved));
  }

  private static PayInState stateOf(FoldOutcome outcome) {
    return outcome.change().orElseThrow().payIn().state();
  }

  private static OnChainTransfer projectionOf(CustodyEvent event) {
    return CustodyEventFixture.projection(
        event.factsFor(CustodyEventFixture.usdc()), event.confirmations(), event.eventAt());
  }

  private static EventFold owned(CustodyEvent event, TransferGuard guard) {
    return CustodyEventFixture.fold(
        event, guard, Optional.of(CustodyEventFixture.awaiting()), Optional.empty());
  }

  private static EventFold unowned(CustodyEvent event, TransferGuard guard, int attempts) {
    return new EventFold(
        lease(attempts),
        event,
        Optional.of(CustodyEventFixture.usdc()),
        Optional.of(guard),
        Optional.empty(),
        Optional.empty(),
        Optional.empty(),
        Optional.empty(),
        false);
  }

  private static EventLease lease(int attempts) {
    return new EventLease(
        CustodyEventFixture.RECEIPT_ID, CustodyEventFixture.LEASE_TOKEN, attempts);
  }

  private static CustodyEvent detected(int confirmations, Instant at) {
    return event(CustodyEventType.TRANSFER_DETECTED, confirmations, at);
  }

  private static CustodyEvent updated(int confirmations, Instant at) {
    return event(CustodyEventType.CONFIRMATIONS_UPDATED, confirmations, at);
  }

  private static CustodyEvent event(CustodyEventType type, int confirmations, Instant at) {
    return CustodyEventFixture.event(type, confirmations, at);
  }
}
