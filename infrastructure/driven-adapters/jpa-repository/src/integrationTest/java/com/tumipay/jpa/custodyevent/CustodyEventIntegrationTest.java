package com.tumipay.jpa.custodyevent;

import static org.assertj.core.api.Assertions.assertThat;

import com.tumipay.jpa.fixture.PostgreSqlCreationFixture;
import com.tumipay.model.asset.AssetDeployment;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CustodyEventIntegrationTest {

  private static PostgreSqlCreationFixture database;

  @BeforeAll
  static void openDatabase() throws SQLException {
    database = new PostgreSqlCreationFixture();
  }

  @AfterAll
  static void closeDatabase() {
    if (database != null) {
      database.close();
    }
  }

  @BeforeEach
  void resetDatabase() throws SQLException {
    database.reset();
  }

  @Test
  void resolvesOnlyActiveDeploymentsOfTheObservedNetwork() throws SQLException {
    database.execute(
        "UPDATE asset_network SET active = FALSE WHERE network_code = 'POLYGON' AND asset_code = 'USDT'");

    List<AssetDeployment> ethereum = database.assets.findActiveDeployments("ETHEREUM");
    List<AssetDeployment> polygon = database.assets.findActiveDeployments("POLYGON");
    List<AssetDeployment> unknown = database.assets.findActiveDeployments("SOLANA");

    assertThat(ethereum).extracting(AssetDeployment::assetCode).containsExactly("USDC", "USDT");
    assertThat(polygon).extracting(AssetDeployment::assetCode).containsExactly("USDC");
    assertThat(unknown).isEmpty();
  }
}
