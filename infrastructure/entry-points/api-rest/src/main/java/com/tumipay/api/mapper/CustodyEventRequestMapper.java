package com.tumipay.api.mapper;

import com.tumipay.api.request.CustodyEventRequest;
import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.custodyevent.CustodyEventType;
import com.tumipay.model.exception.ApplicationProblem;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.model.transfer.TransferIdentity;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Optional;

public final class CustodyEventRequestMapper {

  private CustodyEventRequestMapper() {}

  public static CustodyEvent toEvent(CustodyEventRequest request) {
    String network = request.networkCode();
    return new CustodyEvent(
        request.eventId(),
        CustodyEventType.valueOf(request.eventType()),
        TransferIdentity.evm(network, request.txHash(), request.logIndex()),
        ChainAddress.evm(network, request.fromAddress()),
        ChainAddress.evm(network, request.toAddress()),
        Optional.ofNullable(request.assetCode()),
        Optional.ofNullable(request.tokenContract()).map(token -> ChainAddress.evm(network, token)),
        MinorUnits.parse(request.amount()),
        blockNumber(request.blockNumber()),
        request.confirmations(),
        instant(request.occurredAt(), "occurred_at"),
        instant(request.eventAt(), "event_at"));
  }

  private static long blockNumber(String value) {
    try {
      return Long.parseLong(value);
    } catch (NumberFormatException exception) {
      throw ApplicationProblem.invalid("block_number");
    }
  }

  private static Instant instant(String value, String field) {
    try {
      return OffsetDateTime.parse(value).toInstant();
    } catch (DateTimeParseException exception) {
      throw ApplicationProblem.invalid(field);
    }
  }
}
