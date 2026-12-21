package com.tumipay.persistence.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.model.asset.SupportedAsset;
import com.tumipay.persistence.adapter.JpaAssetRegistry;
import com.tumipay.persistence.fixture.PostgreSqlIntegrationTest;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
@PostgreSqlIntegrationTest
class PostgreSqlFoundationIntegrationTest {

  @Container
  private static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>(
          DockerImageName.parse(
                  "postgres:17.12-bookworm@sha256:d37cf83f425854e3332fe14def56d7f1562ee512fe7b7888b9754e3b62d32a85")
              .asCompatibleSubstituteFor("postgres"));

  private static HikariDataSource ownerDataSource;
  private static HikariDataSource runtimeDataSource;
  private static EntityManagerFactory entityManagerFactory;
  private static Flyway flyway;
  private static TransactionTemplate transaction;
  private static JpaAssetRegistry registry;

  @BeforeAll
  static void migrateAndWireOnlyPersistenceInfrastructure() throws SQLException {
    try (Connection connection =
            DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Statement statement = connection.createStatement()) {
      statement.execute(
          """
          CREATE ROLE tumipay_runtime NOLOGIN;
          CREATE ROLE tumipay_migration NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE;
          ALTER SCHEMA public OWNER TO tumipay_migration
          """);
    }
    ownerDataSource = dataSource(false);
    flyway = Flyway.configure().dataSource(ownerDataSource).cleanDisabled(true).load();
    flyway.migrate();
    runtimeDataSource = dataSource(true);
    LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(runtimeDataSource);
    factory.setPackagesToScan("com.tumipay.persistence");
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "validate"));
    factory.afterPropertiesSet();
    entityManagerFactory = factory.getObject();
    transaction = new TransactionTemplate(new JpaTransactionManager(entityManagerFactory));
    EntityManager entityManager =
        SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
    registry = new JpaAssetRegistry(entityManager);
  }

  @AfterAll
  static void closeInfrastructure() {
    if (entityManagerFactory != null) {
      entityManagerFactory.close();
    }
    if (runtimeDataSource != null) {
      runtimeDataSource.close();
    }
    if (ownerDataSource != null) {
      ownerDataSource.close();
    }
  }

  @Test
  void shouldApplyAndValidateFlywayMigrationsWithoutOrmSchemaGeneration() {
    flyway.validate();

    assertThat(flyway.info().applied()).hasSize(7);
    assertThat(flyway.info().pending()).isEmpty();
    assertThat(entityManagerFactory.isOpen()).isTrue();
  }

  @Test
  void immutableRecordTriggersNameTheRecordTheyProtect() throws SQLException {
    try (Connection connection = ownerDataSource.getConnection();
        Statement statement = connection.createStatement();
        ResultSet triggers =
            statement.executeQuery(
                """
                SELECT string_agg(c.relname || ':' || p.proname, ',' ORDER BY c.relname)
                FROM pg_trigger t
                JOIN pg_class c ON c.oid = t.tgrelid
                JOIN pg_proc p ON p.oid = t.tgfoid
                WHERE NOT t.tgisinternal AND p.proname LIKE 'reject\\_%'
                """)) {
      triggers.next();

      assertThat(triggers.getString(1))
          .isEqualTo(
              String.join(
                  ",",
                  "address_request_redrive:reject_immutable_creation_change",
                  "custody_event_conflict:reject_custody_inbox_record_change",
                  "custody_event_redrive:reject_custody_inbox_record_change",
                  "deposit_address:reject_immutable_creation_change",
                  "journal_entry:reject_ledger_record_change",
                  "ledger_account:reject_ledger_record_change",
                  "ledger_posting:reject_ledger_record_change",
                  "notification_attempt:reject_outbox_record_change",
                  "notification_redrive:reject_outbox_record_change",
                  "outbox_notification:reject_outbox_record_change",
                  "pay_in_metadata:reject_immutable_creation_change",
                  "payer:reject_immutable_creation_change",
                  "state_history:reject_immutable_creation_change"));
    }
  }

  @Test
  void shouldReadTheRegisteredDeploymentWithExactUint256PrecisionAsTheRuntimeRole() {
    SupportedAsset asset =
        transaction.execute(status -> registry.findEnabled("USDC", "ETHEREUM").orElseThrow());

    assertThat(asset.deployment().decimals()).isEqualTo(6);
    assertThat(asset.deployment().deploymentVersion()).isEqualTo(1);
    assertThat(asset.deployment().maximumAmount().value())
        .isEqualTo(BigInteger.TWO.pow(256).subtract(BigInteger.ONE));
    assertThat(asset.deployment().tokenIdentifier())
        .isEqualTo("0x0000000000000000000000000000000000000001");
    assertThat(asset.confirmationPolicy().requiredConfirmations()).isEqualTo(12);
  }

  @Test
  void shouldRejectOutOfRangeRegistryPolicyAndRollbackEarlierWrites() throws SQLException {
    try (Connection connection = ownerDataSource.getConnection()) {
      connection.setAutoCommit(false);
      try (Statement statement = connection.createStatement()) {
        statement.execute("INSERT INTO network VALUES ('SYNTHETIC', 1, TRUE)");
        assertThatThrownBy(
                () -> statement.execute("INSERT INTO network VALUES ('INVALID', 0, TRUE)"))
            .isInstanceOf(SQLException.class)
            .extracting(error -> ((SQLException) error).getSQLState())
            .isEqualTo("23514");
      } finally {
        connection.rollback();
      }
    }
    assertThat(countRows("SELECT count(*) FROM network WHERE code = 'SYNTHETIC'")).isZero();
  }

  @Test
  void shouldRejectDuplicateActiveAssetNetworkDeployment() throws SQLException {
    try (Connection connection = ownerDataSource.getConnection();
        Statement statement = connection.createStatement()) {
      assertThatThrownBy(
              () ->
                  statement.execute(
                      """
                                            INSERT INTO asset_network
                                            SELECT '00000000-0000-4000-8000-000000000099'::uuid,
                                                asset_code, network_code, token_identifier,
                                                2, decimals, max_amount, active
                                            FROM asset_network
                                            WHERE id = '00000000-0000-4000-8000-000000000001'
                                            """))
          .isInstanceOf(SQLException.class)
          .extracting(error -> ((SQLException) error).getSQLState())
          .isEqualTo("23505");
    }
  }

  @Test
  void shouldPreventRuntimeRoleFromChangingRegistryOrCreatingTables() throws SQLException {
    try (Connection connection = runtimeDataSource.getConnection();
        Statement statement = connection.createStatement()) {
      assertThatThrownBy(() -> statement.execute("UPDATE network SET required_confirmations = 1"))
          .isInstanceOf(SQLException.class)
          .extracting(error -> ((SQLException) error).getSQLState())
          .isEqualTo("42501");
      assertThatThrownBy(() -> statement.execute("CREATE TABLE forbidden_table (id INTEGER)"))
          .isInstanceOf(SQLException.class)
          .extracting(error -> ((SQLException) error).getSQLState())
          .isEqualTo("42501");
    }
  }

  @Test
  void migrationsOwnTheSchemaWithoutSuperuserPrivileges() throws SQLException {
    assertThat(
            countRows(
                """
                SELECT count(*) FROM pg_roles
                WHERE rolname = current_user AND NOT rolsuper AND NOT rolcreaterole
                  AND NOT rolbypassrls
                """))
        .isEqualTo(1);
    assertThat(
            countRows(
                """
                SELECT count(*) FROM pg_tables
                WHERE schemaname = 'public' AND tableowner <> 'tumipay_migration'
                """))
        .isZero();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "ALTER TABLE journal_entry DISABLE TRIGGER ALL",
        "TRUNCATE journal_entry CASCADE",
        "UPDATE ledger_posting SET amount = 1",
        "DELETE FROM state_history",
        "DROP TABLE ledger_posting"
      })
  void runtimeRoleCannotBypassFinancialProtections(String attack) throws SQLException {
    try (Connection connection = runtimeDataSource.getConnection();
        Statement statement = connection.createStatement()) {
      assertThatThrownBy(() -> statement.execute(attack))
          .isInstanceOf(SQLException.class)
          .extracting(error -> ((SQLException) error).getSQLState())
          .isEqualTo("42501");
    }
  }

  private static HikariDataSource dataSource(boolean runtimeRole) {
    HikariConfig configuration = new HikariConfig();
    configuration.setJdbcUrl(POSTGRES.getJdbcUrl());
    configuration.setUsername(POSTGRES.getUsername());
    configuration.setPassword(POSTGRES.getPassword());
    configuration.setMaximumPoolSize(3);
    configuration.setConnectionInitSql(
        runtimeRole ? "SET ROLE tumipay_runtime" : "SET ROLE tumipay_migration");
    return new HikariDataSource(configuration);
  }

  private static long countRows(String query) throws SQLException {
    try (Connection connection = ownerDataSource.getConnection();
        Statement statement = connection.createStatement();
        ResultSet rows = statement.executeQuery(query)) {
      rows.next();
      return rows.getLong(1);
    }
  }
}
