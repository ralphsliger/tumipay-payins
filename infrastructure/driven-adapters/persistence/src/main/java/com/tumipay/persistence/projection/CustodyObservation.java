package com.tumipay.persistence.projection;

import com.tumipay.model.custodyevent.CustodyEvent;
import java.util.Optional;
import java.util.UUID;

public record CustodyObservation(
    UUID receiptId,
    CustodyEvent event,
    Optional<UUID> deployment,
    Optional<String> routingAddress) {}
