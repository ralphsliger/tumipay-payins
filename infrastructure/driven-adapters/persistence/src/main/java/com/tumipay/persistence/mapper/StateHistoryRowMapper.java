package com.tumipay.persistence.mapper;

import com.tumipay.model.payin.FinancialEffect;
import com.tumipay.model.payin.PayInState;
import com.tumipay.model.payin.PayInTransition;
import com.tumipay.model.payin.TransitionReason;
import jakarta.persistence.Tuple;
import java.util.Optional;

public final class StateHistoryRowMapper {

  private StateHistoryRowMapper() {}

  public static PayInTransition fromRow(Tuple row) {
    return new PayInTransition(
        row.get("sequence", Number.class).longValue(),
        Optional.ofNullable(row.get("previous_state", String.class)).map(PayInState::valueOf),
        PayInState.valueOf(row.get("state", String.class)),
        PayInEntityMapper.holdReasons(row.get("hold_reasons", String.class)),
        TransitionReason.valueOf(row.get("reason", String.class)),
        PayInEntityMapper.instant(row.get("changed_at")),
        FinancialEffect.valueOf(row.get("financial_effect", String.class)));
  }
}
