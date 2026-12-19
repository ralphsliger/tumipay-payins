package com.tumipay.model.notificationdelivery;

public enum DeliveryStatus {
  PENDING,
  DELIVERED,
  FAILED,
  EXHAUSTED;

  public boolean stopsDelivery() {
    return this == FAILED || this == EXHAUSTED;
  }
}
