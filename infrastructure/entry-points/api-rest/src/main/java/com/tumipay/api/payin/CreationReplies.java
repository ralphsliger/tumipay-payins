package com.tumipay.api.payin;

import java.util.UUID;

public interface CreationReplies {
  Reply find(UUID payInId);

  record Reply(int status, byte[] body) {
    public Reply {
      body = body.clone();
    }

    @Override
    public byte[] body() {
      return body.clone();
    }
  }
}
