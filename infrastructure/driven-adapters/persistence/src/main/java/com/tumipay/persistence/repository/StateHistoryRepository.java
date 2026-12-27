package com.tumipay.persistence.repository;

import com.tumipay.model.payin.PayInTransition;
import com.tumipay.model.payin.query.HistoryPage;
import com.tumipay.persistence.mapper.StateHistoryRowMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public final class StateHistoryRepository {

  private final EntityManager entityManager;

  public HistoryPage findPage(UUID payInId, int limit, Optional<HistoryPage.Cursor> cursor) {
    List<Tuple> rows =
        entityManager
            .createNativeQuery(
                """
                SELECT sequence, previous_state, state, reason, changed_at, financial_effect,
                    hold_reasons
                FROM state_history WHERE pay_in_id = :id AND sequence > :sequence
                ORDER BY sequence LIMIT :limit
                """,
                Tuple.class)
            .setParameter("id", payInId)
            .setParameter("sequence", cursor.map(HistoryPage.Cursor::sequence).orElse(0L))
            .setParameter("limit", limit + 1)
            .getResultList();
    List<PayInTransition> items =
        rows.stream().limit(limit).map(StateHistoryRowMapper::fromRow).toList();
    Optional<HistoryPage.Cursor> next =
        rows.size() > limit
            ? Optional.of(new HistoryPage.Cursor(payInId, items.getLast().sequence()))
            : Optional.empty();
    return new HistoryPage(items, next);
  }
}
