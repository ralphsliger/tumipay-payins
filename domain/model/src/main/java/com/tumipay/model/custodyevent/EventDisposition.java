package com.tumipay.model.custodyevent;

public enum EventDisposition {
  APPLIED,
  AWAITING_ADDRESS,
  UNKNOWN_ADDRESS,
  INVALID_DEPLOYMENT;

  public boolean retriesLater() {
    return this == AWAITING_ADDRESS;
  }
}
