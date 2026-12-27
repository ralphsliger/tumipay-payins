package com.tumipay.custody.adapter;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.payin.AddressAllocation;
import com.tumipay.model.payin.DepositAddress;
import com.tumipay.model.payin.gateways.CustodyProvider;
import com.tumipay.model.transfer.ChainAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class DeterministicCustodyProvider implements CustodyProvider {

  private static final String PROVIDER_CODE = "SIMULATED_CUSTODY";
  private static final int ADDRESS_BYTES = 20;
  private static final int MIXED_GROUPS = 10;
  private static final int PERMANENT_FAILURE_GROUP = 0;
  private static final int TEMPORARY_FAILURE_GROUP = 1;

  private final Mode mode;
  private final Set<UUID> awaitingSimulatedRetry = ConcurrentHashMap.newKeySet();

  public DeterministicCustodyProvider(Mode mode) {
    this.mode = Objects.requireNonNull(mode);
  }

  @Override
  public AddressAllocation allocateDepositAddress(
      UUID payInId, UUID merchantId, AssetDeployment deployment) {
    Objects.requireNonNull(payInId);
    Objects.requireNonNull(merchantId);
    Objects.requireNonNull(deployment);
    byte[] digest = digestOf(payInId, deployment.networkCode());
    return switch (mode) {
      case SUCCESS -> allocated(payInId, deployment.networkCode(), digest);
      case TEMPORARY_FAILURE -> new AddressAllocation.RetryableFailure();
      case PERMANENT_FAILURE -> new AddressAllocation.PermanentFailure();
      case MIXED -> mixed(payInId, deployment.networkCode(), digest);
    };
  }

  private AddressAllocation mixed(UUID payInId, String networkCode, byte[] digest) {
    int group = Byte.toUnsignedInt(digest[ADDRESS_BYTES]) % MIXED_GROUPS;
    if (group == PERMANENT_FAILURE_GROUP) {
      return new AddressAllocation.PermanentFailure();
    }
    if (group == TEMPORARY_FAILURE_GROUP && awaitingSimulatedRetry.add(payInId)) {
      return new AddressAllocation.RetryableFailure();
    }
    awaitingSimulatedRetry.remove(payInId);
    return allocated(payInId, networkCode, digest);
  }

  private static byte[] digestOf(UUID payInId, String networkCode) {
    String identity = PROVIDER_CODE + ":" + networkCode + ":" + payInId;
    return sha256(identity.getBytes(StandardCharsets.UTF_8));
  }

  private static AddressAllocation.Allocated allocated(
      UUID payInId, String networkCode, byte[] digest) {
    String destination = "0x" + HexFormat.of().formatHex(digest, 0, ADDRESS_BYTES);
    return new AddressAllocation.Allocated(
        new DepositAddress(payInId, PROVIDER_CODE, ChainAddress.evm(networkCode, destination)));
  }

  private static byte[] sha256(byte[] identity) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(identity);
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is required for simulated custody", exception);
    }
  }

  public enum Mode {
    SUCCESS,
    TEMPORARY_FAILURE,
    PERMANENT_FAILURE,
    MIXED
  }
}
