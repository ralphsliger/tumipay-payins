package com.tumipay.persistence.mapper;

import com.tumipay.model.asset.AssetDeployment;
import com.tumipay.model.custodyevent.CustodyEvent;
import com.tumipay.model.transfer.ChainAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Optional;

public final class TransferFactsFingerprint {

  private TransferFactsFingerprint() {}

  public static byte[] sha256(byte[] value) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(value);
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is required by the Java platform", exception);
    }
  }

  public static byte[] transferFacts(CustodyEvent event, Optional<AssetDeployment> deployment) {
    String denomination =
        deployment
            .map(resolved -> "deployment:" + resolved.id())
            .orElseGet(
                () ->
                    "unresolved:"
                        + event.assetCode().orElse("")
                        + "/"
                        + event.tokenContract().map(ChainAddress::value).orElse(""));
    String canonical =
        String.join(
            "|",
            event.identity().networkCode(),
            event.identity().transactionHash(),
            Integer.toString(event.identity().logIndex()),
            denomination,
            event.source().value(),
            event.destination().value(),
            event.amount().asString(),
            Long.toString(event.blockNumber()),
            event.occurredAt().toString());
    return sha256(canonical.getBytes(StandardCharsets.UTF_8));
  }
}
