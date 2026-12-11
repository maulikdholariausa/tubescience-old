package com.example.budget;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

public record Reservation(String reservationId, String campaignId, long amountCents, State state,
                          String declineReason) {
    @JsonProperty("outcome")
    public String outcome() {
        return state == State.DECLINED ? "declined" : "approved";
    }

    public enum State {
        RESERVED, CAPTURED, RELEASED, DECLINED;

        @JsonValue
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        static State fromDatabase(String value) {
            return valueOf(value.toUpperCase(Locale.ROOT));
        }
    }
}
