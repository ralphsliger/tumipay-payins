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
import java.util.UUID;

public final class DeterministicCustodyProvider implements CustodyProvider {

  private static final String PROVIDER_CODE = "SIMULATED_CUSTODY";
  private final Mode mode;

  public DeterministicCustodyProvider(Mode mode) {
    this.mode = Objects.requireNonNull(mode);
  }

  @Override
  public AddressAllocation allocateDepositAddress(
      UUID payInId, UUID merchantId, AssetDeployment deployment) {
    Objects.requireNonNull(payInId);
    Objects.requireNonNull(merchantId);
    Objects.requireNonNull(deployment);
    return switch (mode) {
      case SUCCESS -> allocate(payInId, deployment.networkCode());
      case TEMPORARY_FAILURE -> new AddressAllocation.RetryableFailure();
      case PERMANENT_FAILURE -> new AddressAllocation.PermanentFailure();
    };
  }

  private static AddressAllocation.Allocated allocate(UUID payInId, String networkCode) {
    String identity = PROVIDER_CODE + ":" + networkCode + ":" + payInId;
    byte[] digest = sha256(identity.getBytes(StandardCharsets.UTF_8));
    String destination = "0x" + HexFormat.of().formatHex(digest, 0, 20);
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
    PERMANENT_FAILURE
  }
}
