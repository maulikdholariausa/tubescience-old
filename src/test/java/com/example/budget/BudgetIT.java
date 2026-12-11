package com.example.budget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.hikari.connection-init-sql=SET lock_timeout='600ms'")
class BudgetIT {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17.9-alpine")
            .withDatabaseName("budget").withUsername("budget");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired TestRestTemplate client;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;

    @BeforeEach
    void reset() {
        restoreSeed();
        assertSeed();
    }

    @Test
    void seedsExactCampaignsAndResetsRepeatably() {
        approved("new", "camp-2", 200, "reserved");
        restoreSeed();
        assertSeed();
        restoreSeed();
        assertSeed();
    }

    @Test
    void approvesExactBudgetAndKeepsDeclinesSticky() {
        approved("full", "camp-1", 1000, "reserved");
        approved("full", "camp-1", 1000, "reserved");
        var declined = reserve("sticky", "camp-1", 1);
        assertThat(declined.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(declined.getBody().get("state").asText()).isEqualTo("declined");
        assertThat(declined.getBody().get("decline_reason").asText()).isEqualTo("insufficient_budget");
        reconcile();
        failure(settle("sticky", "release"), HttpStatus.CONFLICT, "invalid_transition");
        failure(settle("sticky", "capture"), HttpStatus.CONFLICT, "invalid_transition");

        transition("full", "release", "released");
        transition("full", "release", "already_released");
        failure(settle("full", "capture"), HttpStatus.CONFLICT, "invalid_transition");
        approved("full", "camp-1", 1000, "released");
        var replay = reserve("sticky", "camp-1", 1);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(replay.getBody()).isEqualTo(declined.getBody());
        approved("fresh", "camp-1", 1, "reserved");
        approved("isolated", "camp-2", 2000, "reserved");
    }

    @Test
    void capturesOnceAndConflictsWithDifferentInputsOrRelease() {
        failure(settle("unknown", "capture"), HttpStatus.NOT_FOUND, "reservation_not_found");
        failure(settle("unknown", "release"), HttpStatus.NOT_FOUND, "reservation_not_found");
        approved("charge", "camp-1", 600, "reserved");
        failure(reserve("charge", "camp-1", 601), HttpStatus.CONFLICT, "reservation_id_conflict");
        failure(reserve("charge", "camp-2", 600), HttpStatus.CONFLICT, "reservation_id_conflict");
        failure(reserve("charge", "unknown", 600), HttpStatus.NOT_FOUND, "campaign_not_found");
        transition("charge", "capture", "captured");
        transition("charge", "capture", "already_captured");
        failure(settle("charge", "release"), HttpStatus.CONFLICT, "invalid_transition");
        approved("charge", "camp-1", 600, "captured");
        assertThat(jdbc.queryForList("SELECT id, amount_cents, state FROM reservations"))
                .containsExactly(Map.of("id", "charge", "amount_cents", 600L, "state", "captured"));
    }

    @Test
    void invalidInputsNeverBindIds() {
        for (String amount : new String[]{"0", "-1", "1.5", "1.0", "\"1\"", "true",
                "9223372036854775808", "null", "[]"}) {
            invalid("""
                    {"reservation_id":"correctable","campaign_id":"camp-1","amount_cents":%s}
                    """.formatted(amount));
        }
        invalid("{");
        invalid("{\"reservation_id\":\"correctable\",\"campaign_id\":\"camp-1\"}");
        invalid("{\"campaign_id\":\"camp-1\",\"amount_cents\":2}");
        invalid("{\"reservation_id\":\"correctable\",\"amount_cents\":2}");
        invalid("{\"reservation_id\":\" \",\"campaign_id\":\"camp-1\",\"amount_cents\":1}");
        invalid("{\"reservation_id\":7,\"campaign_id\":\"camp-1\",\"amount_cents\":1}");
        invalid("{\"reservation_id\":\"correctable\",\"campaign_id\":\"camp-1\",\"amount_cents\":2} {}");
        failure(reserve("correctable", "missing", 2), HttpStatus.NOT_FOUND, "campaign_not_found");
        assertSeed();
        approved("correctable", "camp-1", 2, "reserved");
        assertThat(client.getForObject("/api/reservations/correctable", JsonNode.class)
                .path("amount_cents").asLong()).isEqualTo(2);
    }

    @Test
    void rejectsInvalidDatabaseWrites() {
        approved("existing", "camp-1", 1, "reserved");
        for (String sql : new String[]{
                "INSERT INTO reservations VALUES ('existing','camp-1',1,'reserved')",
                "INSERT INTO reservations VALUES ('bad','camp-1',0,'reserved')",
                "INSERT INTO reservations VALUES ('bad','missing',1,'reserved')",
                "INSERT INTO reservations VALUES ('bad','camp-1',1,'bad-state')",
                "INSERT INTO reservations VALUES ('bad','camp-1',1,'declined')",
                "UPDATE campaigns SET reserved_cents=1001 WHERE id='camp-1'",
                "UPDATE campaigns SET spent_cents=-1 WHERE id='camp-1'"}) {
            assertThatThrownBy(() -> jdbc.execute(sql)).isInstanceOf(DataIntegrityViolationException.class);
            reconcile();
        }
    }

    @Test
    void rollsBackWhenReserveBalanceUpdateFails() {
        injectFailure("campaigns");
        try {
            failure(reserve("retry", "camp-1", 600), HttpStatus.INTERNAL_SERVER_ERROR,
                    "unexpected_internal_error");
            assertSeed();
        } finally {
            removeFailure("campaigns");
        }
        approved("retry", "camp-1", 600, "reserved");
    }

    @Test
    void rollsBackWhenTransitionStateUpdateFails() {
        approved("retry", "camp-1", 600, "reserved");
        injectFailure("reservations");
        try {
            failure(settle("retry", "capture"), HttpStatus.INTERNAL_SERVER_ERROR, "unexpected_internal_error");
            assertThat(client.getForObject("/api/reservations/retry", JsonNode.class)
                    .path("state").asText()).isEqualTo("reserved");
        } finally {
            removeFailure("reservations");
        }
        transition("retry", "capture", "captured");
    }

    @Test
    void distinguishesLockTimeoutFromDeclineAndAllowsRetry() throws Exception {
        try (var holder = dataSource.getConnection(); var statement = holder.createStatement()) {
            holder.setAutoCommit(false);
            try {
                statement.execute("SELECT id FROM campaigns WHERE id='camp-1' FOR UPDATE");
                failure(reserve("timed-out", "camp-1", 600), HttpStatus.SERVICE_UNAVAILABLE,
                        "temporary_storage_failure");
                assertSeed();
            } finally {
                holder.rollback();
            }
        }
        approved("timed-out", "camp-1", 600, "reserved");
    }

    @Test
    void rendersAllStatesAndFiltersByCampaign() {
        approved("held", "camp-1", 600, "reserved");
        reserve("decline", "camp-1", 500);
        approved("charge", "camp-2", 200, "reserved");
        transition("charge", "capture", "captured");
        approved("return", "camp-3", 100, "reserved");
        transition("return", "release", "released");
        assertThat(client.getForObject("/", String.class)).contains("Coffee Launch", "Weekend Shoes",
                "Book Club", "held", "decline", "charge", "return", "reserved", "captured", "released",
                "declined", "insufficient_budget", ">400<");
        assertThat(client.getForObject("/?campaign_id=camp-1", String.class))
                .contains(">held<", ">decline<").doesNotContain(">charge<", ">return<");
        assertThat(client.getForObject("/api/reservations?campaign_id=camp-1", JsonNode.class).size()).isEqualTo(2);
    }

    private void restoreSeed() {
        jdbc.execute("""
                BEGIN;
                TRUNCATE reservations, campaigns;
                INSERT INTO campaigns VALUES
                    ('camp-1','Coffee Launch',1000), ('camp-2','Weekend Shoes',2000),
                    ('camp-3','Book Club',500);
                COMMIT;
                """);
    }

    private void assertSeed() {
        assertThat(jdbc.queryForList("SELECT name FROM campaigns ORDER BY id", String.class))
                .containsExactly("Coffee Launch", "Weekend Shoes", "Book Club");
        assertThat(jdbc.queryForList("SELECT budget_cents FROM campaigns ORDER BY id", Long.class))
                .containsExactly(1000L, 2000L, 500L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reservations", Long.class)).isZero();
        reconcile();
    }

    private void injectFailure(String table) {
        jdbc.execute("""
                CREATE FUNCTION fail_test_update() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    RAISE EXCEPTION USING ERRCODE = '23514', MESSAGE = 'Injected test update failure';
                END;
                $$;
                """);
        jdbc.execute("CREATE TRIGGER fail_test BEFORE UPDATE ON " + table
                + " FOR EACH ROW EXECUTE FUNCTION fail_test_update()");
    }

    private void removeFailure(String table) {
        jdbc.execute("DROP TRIGGER fail_test ON " + table);
        jdbc.execute("DROP FUNCTION fail_test_update()");
    }

    private ResponseEntity<JsonNode> reserve(String id, String campaign, long amount) {
        return post("""
                {"reservation_id":"%s","campaign_id":"%s","amount_cents":%d}
                """.formatted(id, campaign, amount));
    }

    private ResponseEntity<JsonNode> post(String raw) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return client.postForEntity("/api/reservations", new HttpEntity<>(raw, headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> settle(String id, String operation) {
        return client.postForEntity("/api/reservations/" + id + "/" + operation, null, JsonNode.class);
    }

    private void approved(String id, String campaign, long amount, String state) {
        var response = reserve(id, campaign, amount);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        var body = response.getBody();
        assertThat(body.path("state").asText()).isEqualTo(state);
        assertThat(body.path("outcome").asText()).isEqualTo("approved");
        assertThat(body.path("reservation_id").asText()).isEqualTo(id);
        assertThat(body.path("campaign_id").asText()).isEqualTo(campaign);
        assertThat(body.path("amount_cents").asLong()).isEqualTo(amount);
        reconcile();
    }

    private void transition(String id, String operation, String expected) {
        var response = settle(id, operation);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().path("result").asText()).isEqualTo(expected);
        reconcile();
    }

    private void invalid(String input) {
        failure(post(input), HttpStatus.BAD_REQUEST, "invalid_request");
    }

    private void failure(ResponseEntity<JsonNode> response, HttpStatus status, String code) {
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getBody().path("code").asText()).isEqualTo(code);
        reconcile();
    }

    private void reconcile() {
        assertThat(jdbc.queryForList("""
                SELECT c.id
                FROM campaigns c LEFT JOIN reservations r ON r.campaign_id=c.id
                GROUP BY c.id
                HAVING c.reserved_cents != COALESCE(SUM(r.amount_cents)
                           FILTER (WHERE r.state='reserved'), 0)
                    OR c.spent_cents != COALESCE(SUM(r.amount_cents)
                           FILTER (WHERE r.state='captured'), 0)
                    OR LEAST(c.reserved_cents, c.spent_cents,
                             c.budget_cents-c.reserved_cents-c.spent_cents) < 0
                """)).isEmpty();
    }
}
