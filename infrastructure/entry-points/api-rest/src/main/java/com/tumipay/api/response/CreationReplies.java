package com.tumipay.api.response;

import java.util.UUID;

public interface CreationReplies {
  CreationReply find(UUID payInId);
}
