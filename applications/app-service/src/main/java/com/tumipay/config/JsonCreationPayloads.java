package com.tumipay.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tumipay.api.mapper.PayInResponseMapper;
import com.tumipay.model.payin.PayInSnapshot;
import com.tumipay.model.payin.PayInTransition;
import com.tumipay.persistence.payload.CreationPayloads;
import com.tumipay.persistence.payload.StoredCreationReply;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class JsonCreationPayloads implements CreationPayloads {

  private static final int CREATED = 201;
  private static final int BAD_GATEWAY = 502;
  private final ObjectMapper json;

  @Override
  public StoredCreationReply allocated(PayInSnapshot payIn) {
    return new StoredCreationReply(CREATED, bytes(PayInResponseMapper.creation(payIn)));
  }

  @Override
  public StoredCreationReply permanentFailure(UUID payInId) {
    return new StoredCreationReply(
        BAD_GATEWAY, bytes(PayInResponseMapper.permanentFailure(payInId)));
  }

  @Override
  public byte[] notification(UUID notificationId, PayInSnapshot payIn, PayInTransition transition) {
    return bytes(PayInResponseMapper.notification(notificationId, payIn, transition));
  }

  private byte[] bytes(Object representation) {
    try {
      return json.writeValueAsBytes(representation);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Creation representation cannot be encoded", exception);
    }
  }
}
