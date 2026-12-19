package com.tumipay.persistence.fixture;

import com.tumipay.model.creation.CreationDetails;
import com.tumipay.model.creation.NewPayIn;
import com.tumipay.model.creation.PayerDetails;
import com.tumipay.model.money.MinorUnits;
import com.tumipay.model.payin.AddressAllocation;
import com.tumipay.model.payin.DepositAddress;
import com.tumipay.model.payin.PayIn;
import com.tumipay.model.payin.PayInSnapshot;
import com.tumipay.model.payin.PayInTerms;
import com.tumipay.model.payin.PayInTransition;
import com.tumipay.model.payin.gateways.CustodyProvider;
import com.tumipay.model.transfer.ChainAddress;
import com.tumipay.persistence.adapter.JpaAssetRegistry;
import com.tumipay.persistence.adapter.JpaCreationStore;
import com.tumipay.persistence.adapter.JpaCustodyEventRepository;
import com.tumipay.persistence.adapter.JpaCustodyEventWork;
import com.tumipay.persistence.adapter.JpaMerchantDirectory;
import com.tumipay.persistence.adapter.JpaPayInReadStore;
import com.tumipay.persistence.payload.CreationPayloads;
import com.tumipay.persistence.payload.StoredCreationReply;
import com.tumipay.usecase.allocatedepositaddress.AllocateDepositAddressUseCase;
import com.tumipay.usecase.createpayin.CreatePayInUseCase;
import com.tumipay.usecase.createpayin.CreationFingerprint;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.flywaydb.core.Flyway;
import org.hibernate.SessionFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

public final class PostgreSqlCreationFixture implements AutoCloseable {

  public static final UUID MERCHANT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
  public static final Instant START = Instant.parse("2030-01-01T12:00:00Z");
  public final MutableClock clock = new MutableClock();
  public final AtomicBoolean failReply = new AtomicBoolean();
  public final AtomicBoolean failNotification = new AtomicBoolean();
  public final AtomicReference<Consumer<String>> statements = new AtomicReference<>(sql -> {});
  private final PostgreSQLContainer<?> postgres;
  private final HikariDataSource owner;
  private final HikariDataSource runtime;
  private final EntityManagerFactory factory;
  public final EntityManager entityManager;
  public final JpaTransactionManager transactions;
  public final JpaAssetRegistry assets;
  public final JpaCreationStore store;
  public final JpaPayInReadStore queries;

  public PostgreSqlCreationFixture() throws SQLException {
    postgres =
        new PostgreSQLContainer<>(
            DockerImageName.parse(
                    "postgres:17.12-bookworm@sha256:d37cf83f425854e3332fe14def56d7f1562ee512fe7b7888b9754e3b62d32a85")
                .asCompatibleSubstituteFor("postgres"));
    postgres.start();
    try (Connection connection =
            DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Statement statement = connection.createStatement()) {
      statement.execute(
          """
          CREATE ROLE tumipay_runtime NOLOGIN;
            CREATE ROLE tumipay_migration NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE;
            ALTER SCHEMA public OWNER TO tumipay_migration
          """);
    }
    owner = dataSource(false);
    Flyway.configure().dataSource(owner).cleanDisabled(true).load().migrate();
    runtime = dataSource(true);
    LocalContainerEntityManagerFactoryBean bean = new LocalContainerEntityManagerFactoryBean();
    bean.setDataSource(runtime);
    bean.setPackagesToScan("com.tumipay.persistence");
    bean.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    StatementInspector inspector =
        sql -> {
          statements.get().accept(sql);
          return sql;
        };
    bean.setJpaPropertyMap(
        Map.of(
            "hibernate.hbm2ddl.auto",
            "validate",
            "hibernate.jdbc.time_zone",
            "UTC",
            "hibernate.generate_statistics",
            true,
            "hibernate.session_factory.statement_inspector",
            inspector));
    bean.afterPropertiesSet();
    factory = bean.getObject();
    entityManager = SharedEntityManagerCreator.createSharedEntityManager(factory);
    transactions = new JpaTransactionManager(factory);
    assets = new JpaAssetRegistry(entityManager);
    store = newStore();
    queries = new JpaPayInReadStore(entityManager, assets, transactions);
  }

  public JpaCreationStore newStore() {
    return new JpaCreationStore(
        entityManager, transactions, assets, clock, new Payloads(), 8, Duration.ofSeconds(30));
  }

  public JpaCustodyEventRepository custodyEvents() {
    return new JpaCustodyEventRepository(entityManager, transactions);
  }

  public JpaCustodyEventWork eventWork(int maximumAttempts) {
    return new JpaCustodyEventWork(
        entityManager,
        transactions,
        assets,
        clock,
        new Payloads(),
        maximumAttempts,
        Duration.ofSeconds(30));
  }

  public CreatePayInUseCase creator(CustodyProvider provider, UUID id, int defaultMinutes) {
    return new CreatePayInUseCase(
        store,
        assets,
        new JpaMerchantDirectory(entityManager),
        destination -> {},
        new AllocateDepositAddressUseCase(store, provider, clock),
        clock,
        () -> id,
        defaultMinutes);
  }

  public void createAllocatedOrder(UUID id) {
    creator(allocatingProvider(), id, 30)
        .execute(details("order-" + id, OptionalInt.empty()), "key-" + id);
  }

  public static String addressOf(UUID id) {
    return "0x00000000" + id.toString().replace("-", "");
  }

  public static CustodyProvider allocatingProvider() {
    return (id, merchant, deployment) ->
        new AddressAllocation.Allocated(
            new DepositAddress(
                id, "SIMULATED_CUSTODY", new ChainAddress("ETHEREUM", addressOf(id))));
  }

  public Connection ownerConnection() throws SQLException {
    return owner.getConnection();
  }

  public Connection runtimeConnection() throws SQLException {
    return runtime.getConnection();
  }

  public CreationDetails details(String clientOrderId, OptionalInt expiration) {
    return new CreationDetails(
        MERCHANT_ID,
        clientOrderId,
        MinorUnits.parse("100000000"),
        "USDC",
        "ETHEREUM",
        "CO",
        URI.create("https://merchant.example.com/tumipay/events"),
        new PayerDetails(
            "SYNTHETIC", "TEST-001", "Synthetic Payer", "payer@example.com", Optional.empty()),
        "",
        expiration,
        Map.of("reference", "synthetic"));
  }

  public NewPayIn order(UUID id, String key, String clientOrderId, int minutes) {
    CreationDetails details = details(clientOrderId, OptionalInt.of(minutes));
    PayInTerms terms =
        new PayInTerms(
            MERCHANT_ID,
            clientOrderId,
            assets.findEnabled("USDC", "ETHEREUM").orElseThrow(),
            details.expectedAmount(),
            clock.instant(),
            clock.instant().plusSeconds(minutes * 60L));
    return new NewPayIn(
        details,
        key,
        CreationFingerprint.calculate(details, minutes),
        1,
        minutes,
        PayIn.create(id, terms));
  }

  public void reset() throws SQLException {
    statements.set(sql -> {});
    clock.set(START);
    failReply.set(false);
    failNotification.set(false);
    execute(
        """
        TRUNCATE payer, pay_in, pay_in_metadata, address_guard, deposit_address, state_history,
            outbox_notification, api_idempotency, address_request, address_request_redrive, transfer,
            transfer_guard, custody_event, custody_event_conflict CASCADE
        """);
    execute("UPDATE asset_network SET active = FALSE WHERE deployment_version > 1");
    execute("UPDATE asset_network SET active = TRUE WHERE deployment_version = 1");
    execute(
        "UPDATE network SET enabled = TRUE, required_confirmations = 12 WHERE code = 'ETHEREUM'");
    factory.unwrap(SessionFactory.class).getStatistics().clear();
  }

  public void execute(String sql, Object... arguments) throws SQLException {
    try (Connection connection = owner.getConnection();
        PreparedStatement statement = prepare(connection, sql, arguments)) {
      statement.execute();
    }
  }

  public void executeAsRuntime(String sql, Object... arguments) throws SQLException {
    try (Connection connection = runtime.getConnection();
        PreparedStatement statement = prepare(connection, sql, arguments)) {
      statement.execute();
    }
  }

  public String text(String sql, Object... arguments) throws SQLException {
    try (Connection connection = owner.getConnection();
        PreparedStatement statement = prepare(connection, sql, arguments);
        ResultSet rows = statement.executeQuery()) {
      rows.next();
      Object result = rows.getObject(1);
      return result == null ? null : result.toString();
    }
  }

  public long count(String sql, Object... arguments) throws SQLException {
    return Long.parseLong(text(sql, arguments));
  }

  public long statementCount() {
    return factory.unwrap(SessionFactory.class).getStatistics().getPrepareStatementCount();
  }

  public TransactionTemplate transaction() {
    return new TransactionTemplate(transactions);
  }

  private static PreparedStatement prepare(Connection connection, String sql, Object[] arguments)
      throws SQLException {
    PreparedStatement statement = connection.prepareStatement(sql);
    for (int index = 0; index < arguments.length; index++) {
      Object value = arguments[index];
      statement.setObject(
          index + 1, value instanceof Instant instant ? instant.atOffset(ZoneOffset.UTC) : value);
    }
    return statement;
  }

  private HikariDataSource dataSource(boolean runtimeRole) {
    HikariConfig config = new HikariConfig();
    config.setJdbcUrl(postgres.getJdbcUrl());
    config.setUsername(postgres.getUsername());
    config.setPassword(postgres.getPassword());
    config.setMaximumPoolSize(6);
    config.setConnectionInitSql(
        runtimeRole ? "SET ROLE tumipay_runtime" : "SET ROLE tumipay_migration");
    return new HikariDataSource(config);
  }

  @Override
  public void close() {
    factory.close();
    runtime.close();
    owner.close();
    postgres.stop();
  }

  public static final class MutableClock extends Clock {
    private final AtomicReference<Instant> now = new AtomicReference<>(START);

    public void set(Instant value) {
      now.set(value);
    }

    public void advance(Duration duration) {
      now.updateAndGet(value -> value.plus(duration));
    }

    @Override
    public Instant instant() {
      return now.get();
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return Clock.fixed(instant(), zone);
    }
  }

  private final class Payloads implements CreationPayloads {
    @Override
    public StoredCreationReply allocated(PayInSnapshot payIn) {
      if (failReply.get()) {
        throw new IllegalStateException("Synthetic reply encoding failure");
      }
      return new StoredCreationReply(
          201,
          ("{\"id\":\"" + payIn.id() + "\",\"state\":\"" + payIn.state() + "\"}")
              .getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public StoredCreationReply permanentFailure(UUID payInId) {
      return new StoredCreationReply(
          502, ("{\"failed\":\"" + payInId + "\"}").getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public byte[] notification(UUID id, PayInSnapshot payIn, PayInTransition transition) {
      if (failNotification.get()) {
        throw new IllegalStateException("Synthetic notification encoding failure");
      }
      return ("{\"id\":\"" + id + "\",\"sequence\":" + transition.sequence() + "}")
          .getBytes(StandardCharsets.UTF_8);
    }
  }
}
