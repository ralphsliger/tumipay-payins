package com.tumipay.model.time;

import static org.assertj.core.api.Assertions.assertThat;

import com.tumipay.model.fixture.JournalEntryFixture;
import com.tumipay.model.fixture.OnChainTransferFixture;
import com.tumipay.model.fixture.PayInFixture;
import com.tumipay.model.ledger.JournalEntry;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.payin.PayInChange;
import com.tumipay.model.payin.PayInSnapshot;
import com.tumipay.model.payin.PayInTerms;
import com.tumipay.model.transfer.OnChainTransfer;
import com.tumipay.model.transfer.TransferFacts;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TimestampPrecisionTest {

  @Test
  void canonicalizationTruncatesWithoutRoundingAcrossDeadline() {
    Instant timestamp = Instant.parse("2026-12-18T12:29:59.999999999Z");
    Instant canonical = Instant.parse("2026-12-18T12:29:59.999999Z");

    assertThat(TimestampPrecision.canonical(timestamp)).isEqualTo(canonical);
    assertThat(TimestampPrecision.canonical(canonical)).isEqualTo(canonical);
    assertThat(canonical).isBefore(PayInFixture.EXPIRES_AT);
  }

  @Test
  void nanosecondFactsMatchStoredMicrosecondsOnReplay() {
    TransferFacts facts = OnChainTransferFixture.facts();
    TransferFacts raw =
        new TransferFacts(
            facts.identity(),
            facts.deployment(),
            facts.source(),
            facts.destination(),
            facts.amount(),
            facts.blockNumber(),
            facts.occurredAt().plusNanos(999));
    OnChainTransfer rawTransfer =
        OnChainTransfer.detected(raw, 12, OnChainTransferFixture.EVENT_AT.plusNanos(999));
    OnChainTransfer storedTransfer =
        OnChainTransfer.detected(facts, 12, OnChainTransferFixture.EVENT_AT);
    OnChainTransfer replay = storedTransfer.updateConfirmations(raw, 12, rawTransfer.lastEventAt());

    assertThat(raw.matches(facts)).isTrue();
    assertThat(rawTransfer.lastEventAt()).isEqualTo(storedTransfer.lastEventAt());
    assertThat(replay).isSameAs(storedTransfer);
    assertThat(replay.hasConflictingFacts()).isFalse();
  }

  @Test
  void orderHistoryAndJournalShareOneCanonicalProcessingTime() {
    PayInTerms original = PayInFixture.terms();
    PayInTerms terms =
        new PayInTerms(
            original.merchantId(),
            original.clientOrderId(),
            original.asset(),
            original.expectedAmount(),
            original.createdAt().plusNanos(999),
            original.expiresAt().plusNanos(999));
    PayInChange creation = PayIn.create(JournalEntryFixture.PAY_IN_ID, terms);
    PayInSnapshot snapshot = creation.payIn().snapshot();
    PayIn restored =
        PayIn.restore(
            new PayInSnapshot(
                snapshot.id(),
                terms,
                snapshot.state(),
                snapshot.holdReasons(),
                snapshot.depositAddress(),
                snapshot.candidate(),
                snapshot.settlement(),
                snapshot.sequence(),
                snapshot.changedAt().plusNanos(999)),
            Optional.empty(),
            Optional.empty());
    JournalEntry template = JournalEntryFixture.settlement();
    JournalEntry journal =
        JournalEntry.settlement(
            template.id(),
            template.payInId(),
            template.transfer(),
            template.amount(),
            template.postings(),
            template.recordedAt().plusNanos(999));
    OnChainTransfer transfer = OnChainTransferFixture.transfer(12);
    PayInChange booked =
        PayInFixture.confirmed()
            .recordSettlement(
                transfer,
                PayInFixture.safety(transfer),
                journal,
                PayInFixture.PROCESSED_AT.plusNanos(999));

    assertThat(terms).isEqualTo(original);
    assertThat(restored.snapshot()).isEqualTo(snapshot);
    assertThat(creation.transitions().getFirst().changedAt()).isEqualTo(original.createdAt());
    assertThat(journal.recordedAt()).isEqualTo(PayInFixture.PROCESSED_AT);
    assertThat(
            PayIn.restore(booked.payIn().snapshot(), Optional.of(journal), Optional.empty())
                .snapshot()
                .changedAt())
        .isEqualTo(journal.recordedAt());
  }
}
