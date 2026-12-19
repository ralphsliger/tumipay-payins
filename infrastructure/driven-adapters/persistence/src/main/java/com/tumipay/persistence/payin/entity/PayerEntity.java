package com.tumipay.persistence.payin.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "payer")
public class PayerEntity {

  @Id private UUID id;

  @Column(name = "document_type", length = 32)
  private String documentType;

  @Column(name = "document_number", length = 64)
  private String documentNumber;

  @Column(name = "full_name", length = 200)
  private String fullName;

  @Column(length = 254)
  private String email;

  @Column(name = "declared_wallet", length = 42)
  private String declaredWallet;

  protected PayerEntity() {}

  public PayerEntity(
      UUID id,
      String documentType,
      String documentNumber,
      String fullName,
      String email,
      String declaredWallet) {
    this.id = id;
    this.documentType = documentType;
    this.documentNumber = documentNumber;
    this.fullName = fullName;
    this.email = email;
    this.declaredWallet = declaredWallet;
  }
}
