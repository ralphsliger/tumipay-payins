package com.tumipay.model.ledger;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.time.TimestampPrecision;
import com.tumipay.model.transfer.TransferFacts;
import com.tumipay.model.transfer.TransferIdentity;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class JournalEntry {

  private final UUID id;
  private final UUID payInId;
  private final TransferIdentity transfer;
  private final EntryKind kind;
  private final MinorUnits amount;
  private final List<LedgerPosting> postings;
  private final Optional<UUID> reversesEntryId;
  private final Instant recordedAt;

  private JournalEntry(
      UUID id,
      UUID payInId,
      TransferIdentity transfer,
      EntryKind kind,
      MinorUnits amount,
      List<LedgerPosting> postings,
      Optional<UUID> reversesEntryId,
      Instant recordedAt) {
    this.id = Objects.requireNonNull(id);
    this.payInId = Objects.requireNonNull(payInId);
    this.transfer = Objects.requireNonNull(transfer);
    this.kind = Objects.requireNonNull(kind);
    this.amount = Objects.requireNonNull(amount);
    this.recordedAt = TimestampPrecision.canonical(recordedAt);
    this.reversesEntryId = Objects.requireNonNull(reversesEntryId);
    validatePostings(postings);
    this.postings = List.copyOf(postings);
  }

  public static JournalEntry settlement(
      UUID id,
      UUID payInId,
      TransferIdentity transfer,
      MinorUnits amount,
      List<LedgerPosting> postings,
      Instant recordedAt) {
    return new JournalEntry(
        id,
        payInId,
        transfer,
        EntryKind.SETTLEMENT,
        amount,
        postings,
        Optional.empty(),
        recordedAt);
  }

  public static JournalEntry settle(
      UUID id, UUID payInId, TransferFacts facts, SettlementAccounts accounts, Instant recordedAt) {
    return settlement(
        id,
        payInId,
        facts.identity(),
        facts.amount(),
        List.of(
            new LedgerPosting(accounts.custody(), PostingSide.DEBIT, facts.amount()),
            new LedgerPosting(accounts.liability(), PostingSide.CREDIT, facts.amount())),
        recordedAt);
  }

  public JournalEntry reverse(UUID reversalId, Instant recordedAt) {
    return reversal(
        reversalId, this, postings.stream().map(LedgerPosting::opposite).toList(), recordedAt);
  }

  public static JournalEntry reversal(
      UUID id, JournalEntry original, List<LedgerPosting> inversePostings, Instant recordedAt) {
    Objects.requireNonNull(original);
    if (original.kind != EntryKind.SETTLEMENT
        || original.id.equals(id)
        || recordedAt.isBefore(original.recordedAt)) {
      throw new LedgerInvariantViolation("Reversal must reference an earlier distinct settlement");
    }
    JournalEntry reversal =
        new JournalEntry(
            id,
            original.payInId,
            original.transfer,
            EntryKind.REVERSAL,
            original.amount,
            inversePostings,
            Optional.of(original.id),
            recordedAt);
    if (!reversal.isExactReversalOf(original)) {
      throw new LedgerInvariantViolation("Reversal must exactly invert its original postings");
    }
    return reversal;
  }

  public boolean isExactReversalOf(JournalEntry original) {
    if (original == null
        || kind != EntryKind.REVERSAL
        || original.kind != EntryKind.SETTLEMENT
        || !reversesEntryId.equals(Optional.of(original.id))
        || !payInId.equals(original.payInId)
        || !transfer.equals(original.transfer)
        || !amount.equals(original.amount)) {
      return false;
    }
    for (LedgerPosting posting : postings) {
      if (original.postings.stream().noneMatch(posting::isInverseOf)) {
        return false;
      }
    }
    return true;
  }

  public UUID merchantId() {
    return postings.stream()
        .map(LedgerPosting::account)
        .filter(account -> account.type() == AccountType.MERCHANT_LIABILITY)
        .findFirst()
        .orElseThrow()
        .merchantId()
        .orElseThrow();
  }

  public AssetDeployment deployment() {
    return postings.get(0).account().deployment();
  }

  public UUID id() {
    return id;
  }

  public UUID payInId() {
    return payInId;
  }

  public TransferIdentity transfer() {
    return transfer;
  }

  public EntryKind kind() {
    return kind;
  }

  public MinorUnits amount() {
    return amount;
  }

  public List<LedgerPosting> postings() {
    return postings;
  }

  public Optional<UUID> reversesEntryId() {
    return reversesEntryId;
  }

  public Instant recordedAt() {
    return recordedAt;
  }

  private void validatePostings(List<LedgerPosting> postings) {
    if (postings == null || postings.size() != 2) {
      throw new LedgerInvariantViolation("Journal requires exactly two postings");
    }
    for (LedgerPosting posting : postings) {
      if (posting == null) {
        throw new LedgerInvariantViolation("Posting cannot be null");
      }
    }
    LedgerPosting first = postings.getFirst();
    LedgerPosting second = postings.getLast();
    requireBalancedPostings(first, second);
    requireAccountingDirections(first, second);
  }

  private void requireBalancedPostings(LedgerPosting first, LedgerPosting second) {
    if (first.side() == second.side()
        || first.account().id().equals(second.account().id())
        || !first.account().deployment().sameDenominationAs(second.account().deployment())
        || !transfer.networkCode().equals(first.account().deployment().networkCode())
        || !amount.equals(first.amount())
        || !amount.equals(second.amount())) {
      throw new LedgerInvariantViolation("Postings must balance exactly within one deployment");
    }
  }

  private void requireAccountingDirections(LedgerPosting first, LedgerPosting second) {
    LedgerPosting debit = first.side() == PostingSide.DEBIT ? first : second;
    LedgerPosting credit = first.side() == PostingSide.CREDIT ? first : second;
    AccountType expectedDebit =
        kind == EntryKind.SETTLEMENT ? AccountType.CUSTODY_ASSET : AccountType.MERCHANT_LIABILITY;
    AccountType expectedCredit =
        kind == EntryKind.SETTLEMENT ? AccountType.MERCHANT_LIABILITY : AccountType.CUSTODY_ASSET;
    if (debit.account().type() != expectedDebit || credit.account().type() != expectedCredit) {
      throw new LedgerInvariantViolation(
          "Posting directions do not match the accounting operation");
    }
  }
}
