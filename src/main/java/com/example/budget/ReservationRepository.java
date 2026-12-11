package com.example.budget;

import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class ReservationRepository {
    private static final String SELECT =
            "SELECT id, campaign_id, amount_cents, state, decline_reason FROM reservations";
    private static final RowMapper<Reservation> MAPPER = (row, index) -> new Reservation(
            row.getString("id"), row.getString("campaign_id"), row.getLong("amount_cents"),
            Reservation.State.fromDatabase(row.getString("state")), row.getString("decline_reason"));
    private final NamedParameterJdbcTemplate jdbc;

    ReservationRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Reservation> find(String id) {
        return jdbc.query(SELECT + " WHERE id = :id", Map.of("id", id), MAPPER).stream().findFirst();
    }

    Optional<Reservation> lock(String id) {
        return jdbc.query(SELECT + " WHERE id = :id FOR UPDATE", Map.of("id", id), MAPPER)
                .stream().findFirst();
    }

    List<Reservation> list(String campaignId) {
        String order = " ORDER BY created_at, id";
        if (campaignId == null) {
            return jdbc.query(SELECT + order, MAPPER);
        }
        return jdbc.query(SELECT + " WHERE campaign_id = :id" + order, Map.of("id", campaignId), MAPPER);
    }

    int insert(Reservation record) {
        return jdbc.update("""
                INSERT INTO reservations (id, campaign_id, amount_cents, state, decline_reason)
                VALUES (:id, :campaign, :amount, :state, :reason)
                ON CONFLICT (id) DO NOTHING
                """, new MapSqlParameterSource()
                .addValue("id", record.reservationId()).addValue("campaign", record.campaignId())
                .addValue("amount", record.amountCents()).addValue("state", record.state().value())
                .addValue("reason", record.declineReason(), Types.VARCHAR));
    }

    int transition(String id, Reservation.State state) {
        return jdbc.update("""
                UPDATE reservations SET state = :state, updated_at = now()
                WHERE id = :id AND state = 'reserved'
                """, Map.of("id", id, "state", state.value()));
    }
}
