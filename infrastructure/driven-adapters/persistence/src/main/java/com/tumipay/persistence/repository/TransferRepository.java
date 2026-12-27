package com.tumipay.persistence.repository;

import com.tumipay.model.payin.query.TransferPage;
import com.tumipay.persistence.mapper.TransferRowMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.persistence.Tuple;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public final class TransferRepository {

  private static final String TRANSFERS_OF_PAY_IN =
      """
      SELECT t.id AS transfer_id, t.network_code, t.transaction_hash, t.log_index,
          t.source_address, t.destination_address, t.amount, t.block_number, t.confirmations,
          t.occurred_at, t.last_event_at, t.recorded_at, t.reorganized, t.conflicting,
          a.id AS deployment_id, a.asset_code, a.network_code AS deployment_network_code,
          a.token_identifier, a.deployment_version, a.decimals, a.max_amount
      FROM transfer t JOIN asset_network a ON a.id = t.deployment_id
      WHERE t.pay_in_id = :id
      """;
  private static final String AFTER_CURSOR = "AND (t.recorded_at, t.id) > (:at, :transferId) ";
  private static final String IN_RECORDED_ORDER = "ORDER BY t.recorded_at, t.id LIMIT :limit";

  private final EntityManager entityManager;

  public TransferPage findPage(UUID payInId, int limit, Optional<TransferPage.Cursor> cursor) {
    List<Tuple> rows = findRows(payInId, limit + 1, cursor);
    List<TransferPage.Item> items =
        rows.stream().limit(limit).map(TransferRowMapper::fromRow).toList();
    Optional<TransferPage.Cursor> next =
        rows.size() > limit
            ? Optional.of(
                new TransferPage.Cursor(
                    payInId, items.getLast().recordedAt(), items.getLast().transferId()))
            : Optional.empty();
    return new TransferPage(items, next);
  }

  private List<Tuple> findRows(UUID payInId, int limit, Optional<TransferPage.Cursor> cursor) {
    String position = cursor.isPresent() ? AFTER_CURSOR : "";
    Query query =
        entityManager
            .createNativeQuery(TRANSFERS_OF_PAY_IN + position + IN_RECORDED_ORDER, Tuple.class)
            .setParameter("id", payInId)
            .setParameter("limit", limit);
    cursor.ifPresent(
        value ->
            query
                .setParameter("at", value.recordedAt())
                .setParameter("transferId", value.transferId()));
    return query.getResultList();
  }
}
