package com.tumipay.persistence.repository;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.ledger.AccountType;
import com.tumipay.model.ledger.EntryKind;
import com.tumipay.model.ledger.JournalEntry;
import com.tumipay.model.ledger.LedgerAccount;
import com.tumipay.model.ledger.LedgerInvariantViolation;
import com.tumipay.model.ledger.LedgerPosting;
import com.tumipay.model.ledger.PostingSide;
import com.tumipay.model.ledger.SettlementAccounts;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.persistence.mapper.PayInEntityMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class JournalRepository {

  private final EntityManager entityManager;
  private final AssetRegistry assets;

  public JournalRepository(EntityManager entityManager, AssetRegistry assets) {
    this.entityManager = entityManager;
    this.assets = assets;
  }

  public void insert(JournalEntry entry) {
    entityManager
        .createNativeQuery(
            """
            INSERT INTO journal_entry(id, kind, pay_in_id, merchant_id, deployment_id, network_code,
                transaction_hash, log_index, amount, reverses_entry_id, recorded_at)
            VALUES (:id, :kind, :payIn, :merchant, :deployment, :network, :hash, :logIndex,
                :amount, :reverses, :recorded)
            """)
        .setParameter("id", entry.id())
        .setParameter("kind", entry.kind().name())
        .setParameter("payIn", entry.payInId())
        .setParameter("merchant", entry.merchantId())
        .setParameter("deployment", entry.deployment().id())
        .setParameter("network", entry.transfer().networkCode())
        .setParameter("hash", entry.transfer().transactionHash())
        .setParameter("logIndex", entry.transfer().logIndex())
        .setParameter("amount", entry.amount().value())
        .setParameter("reverses", entry.reversesEntryId().orElse(null))
        .setParameter("recorded", entry.recordedAt())
        .executeUpdate();
    for (LedgerPosting posting : entry.postings()) {
      entityManager
          .createNativeQuery(
              """
              INSERT INTO ledger_posting(entry_id, account_id, side, amount)
              VALUES (:entry, :account, :side, :amount)
              """)
          .setParameter("entry", entry.id())
          .setParameter("account", posting.account().id())
          .setParameter("side", posting.side().name())
          .setParameter("amount", posting.amount().value())
          .executeUpdate();
    }
  }

  public Optional<JournalEntry> find(UUID entryId) {
    List<Object[]> rows =
        entityManager
            .createNativeQuery(
                """
                SELECT kind, pay_in_id, network_code, transaction_hash, log_index, amount,
                    reverses_entry_id, recorded_at
                FROM journal_entry WHERE id = :id
                """,
                Object[].class)
            .setParameter("id", entryId)
            .getResultList();
    return rows.stream().findFirst().map(row -> restore(entryId, row));
  }

  public SettlementAccounts accounts(UUID merchantId, UUID deploymentId) {
    AssetDeployment deployment = deployment(deploymentId);
    List<Object[]> rows =
        entityManager
            .createNativeQuery(
                """
                SELECT id, account_type FROM ledger_account
                WHERE deployment_id = :deployment
                  AND (account_type = 'CUSTODY_ASSET' OR merchant_id = :merchant)
                ORDER BY account_type
                """,
                Object[].class)
            .setParameter("deployment", deploymentId)
            .setParameter("merchant", merchantId)
            .getResultList();
    if (rows.size() != 2) {
      throw new LedgerInvariantViolation("Settlement accounts are not provisioned");
    }
    return new SettlementAccounts(
        LedgerAccount.custody((UUID) rows.get(0)[0], deployment),
        LedgerAccount.liability((UUID) rows.get(1)[0], merchantId, deployment));
  }

  private JournalEntry restore(UUID entryId, Object[] row) {
    UUID payInId = (UUID) row[1];
    TransferIdentity transfer =
        TransferIdentity.evm((String) row[2], (String) row[3], ((Number) row[4]).intValue());
    MinorUnits amount = new MinorUnits(integer(row[5]));
    Instant recordedAt = PayInEntityMapper.instant(row[7]);
    List<LedgerPosting> postings = postings(entryId);
    if (EntryKind.valueOf((String) row[0]) == EntryKind.SETTLEMENT) {
      return JournalEntry.settlement(entryId, payInId, transfer, amount, postings, recordedAt);
    }
    JournalEntry original =
        find((UUID) row[6])
            .orElseThrow(() -> new LedgerInvariantViolation("Reversal lost its original entry"));
    return JournalEntry.reversal(entryId, original, postings, recordedAt);
  }

  private List<LedgerPosting> postings(UUID entryId) {
    List<Object[]> rows =
        entityManager
            .createNativeQuery(
                """
                SELECT a.id, a.account_type, a.deployment_id, a.merchant_id, p.side, p.amount
                FROM ledger_posting p JOIN ledger_account a ON a.id = p.account_id
                WHERE p.entry_id = :entry ORDER BY p.side DESC
                """,
                Object[].class)
            .setParameter("entry", entryId)
            .getResultList();
    List<LedgerPosting> postings = new ArrayList<>();
    Map<UUID, AssetDeployment> deployments = new HashMap<>();
    for (Object[] row : rows) {
      LedgerAccount account =
          new LedgerAccount(
              (UUID) row[0],
              AccountType.valueOf((String) row[1]),
              deployments.computeIfAbsent((UUID) row[2], this::deployment),
              Optional.ofNullable((UUID) row[3]));
      postings.add(
          new LedgerPosting(
              account, PostingSide.valueOf((String) row[4]), new MinorUnits(integer(row[5]))));
    }
    return postings;
  }

  private static BigInteger integer(Object value) {
    return value instanceof BigDecimal decimal ? decimal.toBigIntegerExact() : (BigInteger) value;
  }

  private AssetDeployment deployment(UUID deploymentId) {
    return assets
        .findDeployment(deploymentId)
        .orElseThrow(() -> new LedgerInvariantViolation("Ledger deployment is not registered"));
  }
}
