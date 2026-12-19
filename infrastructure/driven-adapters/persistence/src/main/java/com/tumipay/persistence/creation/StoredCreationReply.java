package com.tumipay.persistence.creation;

public record StoredCreationReply(int status, byte[] body) {

  public StoredCreationReply {
    body = body.clone();
  }

  @Override
  public byte[] body() {
    return body.clone();
  }
}
