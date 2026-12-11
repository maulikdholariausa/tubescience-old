package com.example.budget;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class CampaignRepository {
    private final NamedParameterJdbcTemplate jdbc;

    CampaignRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final String SELECT = """
            SELECT id, name, budget_cents, reserved_cents, spent_cents,
                   budget_cents - spent_cents - reserved_cents AS available_cents
            FROM campaigns
            """;
    private static final RowMapper<Campaign> MAPPER = (row, index) -> new Campaign(
            row.getString("id"), row.getString("name"), row.getLong("budget_cents"),
            row.getLong("reserved_cents"), row.getLong("spent_cents"), row.getLong("available_cents"));

    List<Campaign> findAll() {
        return jdbc.query(SELECT + " ORDER BY id", MAPPER);
    }

    Optional<Campaign> find(String id) {
        return jdbc.query(SELECT + " WHERE id = :id", Map.of("id", id), MAPPER).stream().findFirst();
    }

    Optional<Campaign> lock(String id) {
        return jdbc.query(SELECT + " WHERE id = :id FOR UPDATE", Map.of("id", id), MAPPER)
                .stream().findFirst();
    }

    boolean insertIfAbsent(String id, String name, long budget) {
        return jdbc.update("""
                INSERT INTO campaigns (id, name, budget_cents) VALUES (:id, :name, :budget)
                ON CONFLICT (id) DO NOTHING
                """, Map.of("id", id, "name", name, "budget", budget)) == 1;
    }

    int reserve(String id, long amount) {
        return jdbc.update("""
                UPDATE campaigns SET reserved_cents = reserved_cents + :amount
                WHERE id = :id AND budget_cents - spent_cents - reserved_cents >= :amount
                """, Map.of("id", id, "amount", amount));
    }

    int settle(String id, long amount, boolean capture) {
        return jdbc.update("""
                UPDATE campaigns SET reserved_cents = reserved_cents - :amount,
                                     spent_cents = spent_cents + :spend
                WHERE id = :id AND reserved_cents >= :amount
                """, Map.of("id", id, "amount", amount, "spend", capture ? amount : 0L));
    }
}
