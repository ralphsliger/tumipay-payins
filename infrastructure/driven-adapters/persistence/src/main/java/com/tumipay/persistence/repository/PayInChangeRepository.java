package com.tumipay.persistence.repository;

import com.tumipay.model.asset.gateways.AssetRegistry;
import com.tumipay.model.payin.PayInChange;
import com.tumipay.model.payin.PayInSnapshot;
import com.tumipay.model.payin.PayInTransition;
import com.tumipay.model.payin.SettlementReference;
import com.tumipay.model.transfer.TransferIdentity;
import com.tumipay.persistence.entity.PayInEntity;
import com.tumipay.persistence.mapper.PayInEntityMapper;
import com.tumipay.persistence.payload.NotificationPayloads;
import jakarta.persistence.EntityManager;
import java.util.UUID;

public final class PayInChangeRepository {

  private final EntityManager entityManager;
  private final NotificationPayloads payloads;
  private final JournalRepository journals;

  public PayInChangeRepository(
      EntityManager entityManager, NotificationPayloads payloads, AssetRegistry assets) {
    this.entityManager = entityManager;
    this.payloads = payloads;
    this.journals = new JournalRepository(entityManager, assets);
  }

  public void apply(PayInEntity entity, PayInChange change) {
    PayInSnapshot snapshot = change.payIn().snapshot();
    change.journal().ifPresent(journals::insert);
    entity.changeSettlement(
        snapshot.settlement().map(SettlementReference::entryId),
        snapshot.settlement().flatMap(SettlementReference::reversalEntryId));
    entity.changeState(
        snapshot.state().name(),
        snapshot.sequence(),
        snapshot.changedAt(),
        PayInEntityMapper.holdReasons(snapshot.holdReasons()),
        snapshot.candidate().map(TransferIdentity::transactionHash),
        snapshot.candidate().map(TransferIdentity::logIndex));
    for (PayInTransition transition : change.transitions()) {
      UUID historyId = appendHistory(entity.id(), transition);
      appendNotification(entity, snapshot, transition, historyId);
    }
    entityManager.flush();
  }

  private UUID appendHistory(UUID payInId, PayInTransition transition) {
    UUID historyId = UUID.randomUUID();
    entityManager
        .createNativeQuery(
            """
            INSERT INTO state_history(id, pay_in_id, sequence, previous_state, state, reason,
                financial_effect, changed_at, hold_reasons)
            VALUES (:history, :id, :sequence, :previous, :state, :reason, :effect, :at, :reasons)
            """)
        .setParameter("history", historyId)
        .setParameter("id", payInId)
        .setParameter("sequence", transition.sequence())
        .setParameter("previous", transition.previous().map(Enum::name).orElse(null))
        .setParameter("state", transition.state().name())
        .setParameter("reason", transition.reason().name())
        .setParameter("effect", transition.financialEffect().name())
        .setParameter("at", transition.changedAt())
        .setParameter("reasons", PayInEntityMapper.holdReasons(transition.holdReasons()))
        .executeUpdate();
    return historyId;
  }

  private void appendNotification(
      PayInEntity entity, PayInSnapshot snapshot, PayInTransition transition, UUID historyId) {
    UUID notificationId = UUID.randomUUID();
    String key =
        (String)
            entityManager
                .createNativeQuery(
                    "SELECT signing_key_reference FROM merchant WHERE id = :merchant")
                .setParameter("merchant", entity.merchantId())
                .getSingleResult();
    entityManager
        .createNativeQuery(
            """
            INSERT INTO outbox_notification(id, history_id, pay_in_id, sequence, destination,
                signing_key_reference, payload)
            VALUES (:notification, :history, :id, :sequence, :destination, :key, :payload)
            """)
        .setParameter("notification", notificationId)
        .setParameter("history", historyId)
        .setParameter("id", entity.id())
        .setParameter("sequence", transition.sequence())
        .setParameter("destination", entity.webhookUrl())
        .setParameter("key", key)
        .setParameter("payload", payloads.notification(notificationId, snapshot, transition))
        .executeUpdate();
  }
}
