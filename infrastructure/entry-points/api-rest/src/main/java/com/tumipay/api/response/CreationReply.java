package com.tumipay.api.response;

public record CreationReply(int status, byte[] body) {
  public CreationReply {
    body = body.clone();
  }

  @Override
  public byte[] body() {
    return body.clone();
  }
}
