package com.tumipay.persistence.repository;

import com.tumipay.model.payin.DepositAddress;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public final class DepositAddressRepository {

  private final EntityManager entityManager;

  public void assign(DepositAddress address) {
    claimOwnership(address);
    entityManager
        .createNativeQuery(
            """
            INSERT INTO deposit_address(pay_in_id, network_code, address, provider_code)
            VALUES (:id, :network, :address, :provider)
            """)
        .setParameter("id", address.payInId())
        .setParameter("network", address.address().networkCode())
        .setParameter("address", address.address().value())
        .setParameter("provider", address.providerCode())
        .executeUpdate();
  }

  private void claimOwnership(DepositAddress address) {
    int claimed =
        entityManager
            .createNativeQuery(
                """
                UPDATE address_guard SET pay_in_id = :id
                WHERE network_code = :network AND address = :address
                  AND (pay_in_id IS NULL OR pay_in_id = :id)
                """)
            .setParameter("id", address.payInId())
            .setParameter("network", address.address().networkCode())
            .setParameter("address", address.address().value())
            .executeUpdate();
    if (claimed != 1) {
      throw new IllegalStateException("Deposit destination is already assigned");
    }
  }

  public void requeueEarlyEvents(DepositAddress address, Instant now) {
    entityManager
        .createNativeQuery(
            """
            UPDATE custody_event
            SET status = 'PENDING', disposition = NULL, processed_at = NULL, attempts = 0,
                next_attempt_at = :now
            WHERE network_code = :network AND routing_address = :address
              AND (status IN ('PENDING', 'EXHAUSTED')
                   OR (status = 'QUARANTINED' AND disposition = 'UNKNOWN_ADDRESS'))
            """)
        .setParameter("now", now)
        .setParameter("network", address.address().networkCode())
        .setParameter("address", address.address().value())
        .executeUpdate();
  }
}
