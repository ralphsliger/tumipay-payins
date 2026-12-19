package com.tumipay.persistence.payin.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigInteger;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Entity
@Table(name = "pay_in")
public class PayInEntity {

  @Id private UUID id;

  @Column(name = "payer_id")
  private UUID payerId;

  @Column(name = "merchant_id")
  private UUID merchantId;

  @Column(name = "deployment_id")
  private UUID deploymentId;

  @Column(name = "network_code", length = 32)
  private String networkCode;

  @Column(name = "client_order_id", length = 128)
  private String clientOrderId;

  @Column(name = "expected_amount", precision = 78, scale = 0)
  private BigInteger expectedAmount;

  @Column(name = "maximum_amount", precision = 78, scale = 0)
  private BigInteger maximumAmount;

  private int decimals;

  @Column(name = "required_confirmations")
  private int requiredConfirmations;

  @Column(name = "country_code", length = 2)
  private String countryCode;

  @Column(length = 512)
  private String description;

  @Column(name = "webhook_url", length = 2048)
  private String webhookUrl;

  @Column(length = 32)
  private String state;

  @Column(name = "history_sequence")
  private long historySequence;

  @Column(name = "created_at")
  private Instant createdAt;

  @Column(name = "expires_at")
  private Instant expiresAt;

  @Column(name = "changed_at")
  private Instant changedAt;

  @Column(name = "hold_reasons", length = 256)
  private String holdReasons = "";

  @Column(name = "candidate_transaction_hash", length = 66)
  private String candidateTransactionHash;

  @Column(name = "candidate_log_index")
  private Integer candidateLogIndex;

  @Column(name = "settlement_entry_id")
  private UUID settlementEntryId;

  @Column(name = "reversal_entry_id")
  private UUID reversalEntryId;

  protected PayInEntity() {}

  public PayInEntity(
      UUID id,
      UUID merchantId,
      UUID deploymentId,
      String networkCode,
      String clientOrderId,
      BigInteger expectedAmount,
      BigInteger maximumAmount,
      int decimals,
      int requiredConfirmations,
      String countryCode,
      String description,
      String webhookUrl,
      String state,
      long historySequence,
      Instant createdAt,
      Instant expiresAt,
      Instant changedAt) {
    this.id = id;
    this.payerId = id;
    this.merchantId = merchantId;
    this.deploymentId = deploymentId;
    this.networkCode = networkCode;
    this.clientOrderId = clientOrderId;
    this.expectedAmount = expectedAmount;
    this.maximumAmount = maximumAmount;
    this.decimals = decimals;
    this.requiredConfirmations = requiredConfirmations;
    this.countryCode = countryCode;
    this.description = description;
    this.webhookUrl = webhookUrl;
    this.state = state;
    this.historySequence = historySequence;
    this.createdAt = createdAt;
    this.expiresAt = expiresAt;
    this.changedAt = changedAt;
  }

  public void changeState(
      String state,
      long sequence,
      Instant changedAt,
      String holdReasons,
      Optional<String> candidateTransactionHash,
      Optional<Integer> candidateLogIndex) {
    this.state = state;
    this.historySequence = sequence;
    this.changedAt = changedAt;
    this.holdReasons = holdReasons;
    this.candidateTransactionHash = candidateTransactionHash.orElse(null);
    this.candidateLogIndex = candidateLogIndex.orElse(null);
  }

  public void changeSettlement(Optional<UUID> settlementEntryId, Optional<UUID> reversalEntryId) {
    this.settlementEntryId = settlementEntryId.orElse(null);
    this.reversalEntryId = reversalEntryId.orElse(null);
  }

  public Optional<UUID> settlementEntryId() {
    return Optional.ofNullable(settlementEntryId);
  }

  public Optional<UUID> reversalEntryId() {
    return Optional.ofNullable(reversalEntryId);
  }

  public String holdReasons() {
    return holdReasons;
  }

  public Optional<String> candidateTransactionHash() {
    return Optional.ofNullable(candidateTransactionHash);
  }

  public Optional<Integer> candidateLogIndex() {
    return Optional.ofNullable(candidateLogIndex);
  }

  public UUID id() {
    return id;
  }

  public UUID merchantId() {
    return merchantId;
  }

  public UUID deploymentId() {
    return deploymentId;
  }

  public String networkCode() {
    return networkCode;
  }

  public String clientOrderId() {
    return clientOrderId;
  }

  public BigInteger expectedAmount() {
    return expectedAmount;
  }

  public BigInteger maximumAmount() {
    return maximumAmount;
  }

  public int decimals() {
    return decimals;
  }

  public int requiredConfirmations() {
    return requiredConfirmations;
  }

  public String countryCode() {
    return countryCode;
  }

  public String description() {
    return description;
  }

  public String webhookUrl() {
    return webhookUrl;
  }

  public String state() {
    return state;
  }

  public long historySequence() {
    return historySequence;
  }

  public Instant createdAt() {
    return createdAt;
  }

  public Instant expiresAt() {
    return expiresAt;
  }

  public Instant changedAt() {
    return changedAt;
  }
}
