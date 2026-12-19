package com.tumipay.persistence.creation;

import com.tumipay.model.creation.CreationRecord;
import java.util.UUID;

public final class CreationRecordMapper {

  private CreationRecordMapper() {}

  public static CreationRecord fromRow(Object[] row) {
    return new CreationRecord(
        (UUID) row[0],
        (String) row[1],
        ((Number) row[2]).intValue(),
        ((Number) row[3]).intValue(),
        CreationRecord.Status.valueOf((String) row[4]));
  }
}
