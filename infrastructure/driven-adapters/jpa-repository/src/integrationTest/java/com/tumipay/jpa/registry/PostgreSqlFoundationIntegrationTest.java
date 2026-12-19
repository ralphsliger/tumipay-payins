package com.tumipay.jpa.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tumipay.jpa.registry.entity.AssetNetworkEntity;
import com.tumipay.jpa.registry.repository.AssetNetworkJpaRepository;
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
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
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
  private static AssetNetworkJpaRepository repository;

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
    factory.setPackagesToScan("com.tumipay.jpa");
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "validate"));
    factory.afterPropertiesSet();
    entityManagerFactory = factory.getObject();
    transaction = new TransactionTemplate(new JpaTransactionManager(entityManagerFactory));
    EntityManager entityManager =
        SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
    repository =
        new JpaRepositoryFactory(entityManager).getRepository(AssetNetworkJpaRepository.class);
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

    assertThat(flyway.info().applied()).hasSize(6);
    assertThat(flyway.info().pending()).isEmpty();
    assertThat(entityManagerFactory.isOpen()).isTrue();
  }

  @Test
  void shouldReadTheRegisteredDeploymentWithExactUint256PrecisionThroughJpa() {
    AssetNetworkEntity deployment =
        transaction.execute(
            status ->
                repository
                    .findByNetworkCodeAndAssetCodeAndActiveTrue("ETHEREUM", "USDC")
                    .orElseThrow());

    assertThat(deployment).isNotNull();
    assertThat(deployment.getDecimals()).isEqualTo(6);
    assertThat(deployment.getDeploymentVersion()).isEqualTo(1);
    assertThat(deployment.getMaxAmount())
        .isEqualTo(BigInteger.TWO.pow(256).subtract(BigInteger.ONE));
    assertThat(deployment.getTokenIdentifier())
        .isEqualTo("0x0000000000000000000000000000000000000001");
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
