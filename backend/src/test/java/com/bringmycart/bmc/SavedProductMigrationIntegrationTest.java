package com.bringmycart.bmc;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import com.bringmycart.bmc.productintelligence.comparison.ApiShCreditBudget;
import com.bringmycart.bmc.productintelligence.comparison.ApiShProperties;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles("test")
@SpringBootTest
@Import(TestJwtConfiguration.class)
class SavedProductMigrationIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void populatedV9UpgradePreservesAvailabilityAndUnrelatedProductFields() {
        String schema = "populated_v9";
        migrate(schema, "9", false);
        var values = Arrays.asList("In Stock", "IN_STOCK", "in_stock", "Out of Stock", "OUT_OF_STOCK",
            null, "UNKNOWN", "Backorder");
        seedProducts(schema, values);
        var before = productSnapshots(schema);

        migrate(schema, "12", false);

        assertThat(availability(schema)).containsExactly("IN_STOCK", "IN_STOCK", "IN_STOCK",
            "OUT_OF_STOCK", "OUT_OF_STOCK", "UNKNOWN", "UNKNOWN", "UNKNOWN");
        assertThat(productSnapshots(schema)).isEqualTo(before);
        assertThat(jdbcTemplate.queryForObject("select count(*) from " + schema
            + ".saved_products where product_category = 'ELECTRONICS'", Integer.class)).isEqualTo(values.size());
    }

    @Test
    void existingV11UpgradeDoesNotGuessPreviouslyLostAvailability() {
        String schema = "existing_v11";
        migrate(schema, "9", true);
        seedProducts(schema, List.of("In Stock", "in_stock", "out_of_stock"));
        // Simulate a database that already ran the original V10 without the new callback.
        migrate(schema, "11", true);
        assertThat(availability(schema)).containsExactly("UNKNOWN", "IN_STOCK", "OUT_OF_STOCK");
        // An older application can still write a recognizable raw value after the upgrade.
        jdbcTemplate.update("update existing_v11.saved_products set availability = 'Out of Stock' where asin = 'B000000002'");
        var before = productSnapshots(schema);

        migrate(schema, "12", false);

        assertThat(availability(schema)).containsExactly("UNKNOWN", "IN_STOCK", "OUT_OF_STOCK");
        assertThat(productSnapshots(schema)).isEqualTo(before);
    }

    private void migrate(String schema, String target, boolean skipCallbacks) {
        Flyway flyway = Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
            .schemas(schema).defaultSchema(schema)
            .target(MigrationVersion.fromVersion(target)).skipDefaultCallbacks(skipCallbacks)
            .load();
        flyway.migrate();
        assertThat(flyway.info().current().getVersion()).isEqualTo(MigrationVersion.fromVersion(target));
    }

    private void seedProducts(String schema, List<String> stockValues) {
        UUID user = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO " + schema + ".users"
            + " (id, email, password_hash, role, created_at, updated_at)"
            + " VALUES (?, 'migration@example.test', 'unused-fixture', 'CUSTOMER', now(), now())", user);
        for (int i = 0; i < stockValues.size(); i++) {
            String asin = "B00000000" + i;
            String url = "https://www.amazon.in/dp/" + asin;
            jdbcTemplate.update(("INSERT INTO %s.saved_products "
                + "(id, user_id, asin, retailer_product_id, original_url, canonical_url, title, brand, final_price,"
                + " image_url, availability, enrichment_status, metadata_source, product_categories,"
                + " product_specifications, variant_label, created_at, updated_at)"
                + " VALUES (?, ?, ?, ?, ?, ?, 'Saved phone', 'Example', 29999.00,"
                + " 'https://example.test/product.png', ?, 'COMPLETED', 'AXESSO',"
                + " '[\"Electronics\"]'::jsonb, '{\"Storage\":\"256GB\"}'::jsonb, 'Silver', now(), now())")
                .formatted(schema), UUID.randomUUID(), user, asin, asin, url, url, stockValues.get(i));
        }
    }

    private List<String> availability(String schema) {
        return jdbcTemplate.queryForList("select availability from " + schema + ".saved_products order by asin", String.class);
    }

    private List<String> productSnapshots(String schema) {
        return jdbcTemplate.queryForList("select (to_jsonb(p) - 'availability' - 'product_category'"
            + " - 'model_number' - 'gtin')::text from " + schema + ".saved_products p order by asin", String.class);
    }

    @Test
    void flywayCreatesSavedProductsSchemaAndConstraints() {
        // PostgreSQL catalogs also contain the separate version-upgrade fixtures in this container.
        Integer tableCount = jdbcTemplate.queryForObject(
            "select count(*) from information_schema.tables where table_schema = 'public' and table_name = 'saved_products'",
            Integer.class);
        Integer uniqueConstraintCount = jdbcTemplate.queryForObject(
            "select count(*) from pg_constraint where conrelid = 'public.saved_products'::regclass"
                + " and conname = 'uk_saved_products_user_asin'", Integer.class);
        Integer foreignKeyCount = jdbcTemplate.queryForObject(
            "select count(*) from pg_constraint where conrelid = 'public.saved_products'::regclass"
                + " and conname = 'fk_saved_products_user'", Integer.class);
        Integer variantUniqueConstraintCount = jdbcTemplate.queryForObject(
            "select count(*) from pg_constraint where conrelid = 'public.saved_products'::regclass"
                + " and conname = 'uk_saved_products_user_retailer_product_variant'", Integer.class);
        Integer categoryColumnCount = jdbcTemplate.queryForObject(
            "select count(*) from information_schema.columns where table_schema = 'public'"
                + " and table_name = 'saved_products' and column_name = 'product_category'", Integer.class);
        Integer modelNumberColumnCount = jdbcTemplate.queryForObject(
            "select count(*) from information_schema.columns where table_schema = 'public'"
                + " and table_name = 'saved_products' and column_name = 'model_number'", Integer.class);
        Integer gtinColumnCount = jdbcTemplate.queryForObject(
            "select count(*) from information_schema.columns where table_schema = 'public'"
                + " and table_name = 'saved_products' and column_name = 'gtin'", Integer.class);

        assertThat(tableCount).isEqualTo(1);
        assertThat(uniqueConstraintCount).isEqualTo(1);
        assertThat(foreignKeyCount).isEqualTo(1);
        assertThat(variantUniqueConstraintCount).isEqualTo(1);
        assertThat(categoryColumnCount).isEqualTo(1);
        assertThat(modelNumberColumnCount).isEqualTo(1);
        assertThat(gtinColumnCount).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
            "select count(*) from public.saved_products where product_category = 'OTHER'", Integer.class)).isZero();
    }

    @Test
    void flywayCreatesPersistentApiShCreditUsageTable() {
        Integer tableCount = jdbcTemplate.queryForObject(
            "select count(*) from information_schema.tables where table_schema = 'public' and table_name = 'api_sh_credit_usage'",
            Integer.class);
        Integer constraintCount = jdbcTemplate.queryForObject(
            "select count(*) from pg_constraint where conrelid = 'public.api_sh_credit_usage'::regclass"
                + " and conname = 'chk_api_sh_credit_usage_nonnegative'", Integer.class);
        assertThat(tableCount).isEqualTo(1);
        assertThat(constraintCount).isEqualTo(1);
    }

    @Test
    void concurrentApiShCreditReservationsNeverExceedConfiguredMonthlyBudget() throws Exception {
        var accountingPeriod = java.time.LocalDate.now(java.time.ZoneOffset.UTC).withDayOfMonth(1);
        jdbcTemplate.update("delete from api_sh_credit_usage where accounting_period=?", accountingPeriod);
        ApiShProperties properties = new ApiShProperties();
        properties.setMonthlyBudgetCredits(10);
        ApiShCreditBudget apiShCreditBudget = new ApiShCreditBudget(jdbcTemplate, properties);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(16);
        try {
            var start = new java.util.concurrent.CountDownLatch(1);
            var attempts = java.util.stream.IntStream.range(0, 30)
                .mapToObj(i -> executor.submit(() -> {
                    start.await();
                    return apiShCreditBudget.reserve(1);
                })).toList();
            start.countDown();
            long accepted = 0;
            for (var attempt : attempts) if (attempt.get()) accepted++;
            assertThat(accepted).isEqualTo(10);
            assertThat(jdbcTemplate.queryForObject("select reserved_credits from api_sh_credit_usage where accounting_period=?",
                Integer.class, accountingPeriod))
                .isEqualTo(10);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void mixedCreditCostsCannotOverReserveOrLosePersistedUsage() throws Exception {
        var accountingPeriod = java.time.LocalDate.now(java.time.ZoneOffset.UTC).withDayOfMonth(1);
        jdbcTemplate.update("delete from api_sh_credit_usage where accounting_period=?", accountingPeriod);
        ApiShProperties properties = new ApiShProperties();
        properties.setMonthlyBudgetCredits(10);
        ApiShCreditBudget budget = new ApiShCreditBudget(jdbcTemplate, properties);
        int[] costs = {3, 1, 2, 3, 1, 2, 3, 1, 2, 3, 1, 2};
        var executor = java.util.concurrent.Executors.newFixedThreadPool(costs.length);
        try {
            var start = new java.util.concurrent.CountDownLatch(1);
            var attempts = java.util.Arrays.stream(costs).mapToObj(cost -> executor.submit(() -> {
                start.await();
                return new java.util.AbstractMap.SimpleImmutableEntry<>(cost, budget.reserve(cost));
            })).toList();
            start.countDown();
            int acceptedCredits = 0;
            for (var attempt : attempts) {
                var reservation = attempt.get();
                if (reservation.getValue()) acceptedCredits += reservation.getKey();
            }

            Integer persisted = jdbcTemplate.queryForObject(
                "select reserved_credits from api_sh_credit_usage where accounting_period=?", Integer.class,
                accountingPeriod);
            assertThat(acceptedCredits).isPositive().isLessThanOrEqualTo(10);
            assertThat(persisted).isEqualTo(acceptedCredits);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void apiShReservationsRemainInDatabaseForAReplacementBudgetClient() {
        var accountingPeriod = java.time.LocalDate.now(java.time.ZoneOffset.UTC).withDayOfMonth(1);
        jdbcTemplate.update("delete from api_sh_credit_usage where accounting_period=?", accountingPeriod);
        ApiShProperties properties = new ApiShProperties();
        properties.setMonthlyBudgetCredits(4);
        ApiShCreditBudget firstClient = new ApiShCreditBudget(jdbcTemplate, properties);
        ApiShCreditBudget replacementClient = new ApiShCreditBudget(jdbcTemplate, properties);

        assertThat(firstClient.reserve(3)).isTrue();
        assertThat(replacementClient.reserve(2)).isFalse();
        assertThat(jdbcTemplate.queryForObject("select reserved_credits from api_sh_credit_usage where accounting_period=?",
            Integer.class, accountingPeriod)).isEqualTo(3);
    }
}
