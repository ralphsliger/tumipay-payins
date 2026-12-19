package com.tumipay.model.notificationdelivery;

public enum FailureCategory {
  TRANSPORT,
  HTTP_STATUS,
  REDIRECT,
  DESTINATION_REJECTED,
  SIGNING_KEY_UNAVAILABLE
}
