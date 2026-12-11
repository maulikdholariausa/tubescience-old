package com.example.budget;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.io.IOException;

public record ReserveRequest(
        @NotNull @Pattern(regexp = ID_PATTERN)
        @JsonDeserialize(using = StrictString.class) String reservationId,
        @NotNull @Pattern(regexp = ID_PATTERN)
        @JsonDeserialize(using = StrictString.class) String campaignId,
        @NotNull @Positive @JsonDeserialize(using = StrictLong.class) Long amountCents) {
    public static final String ID_PATTERN = "[A-Za-z0-9_-]{1,128}";

    public static final class StrictLong extends JsonDeserializer<Long> {
        @Override
        public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return context.reportInputMismatch(Long.class, "Expected an integer JSON token");
            }
            return parser.getLongValue();
        }
    }

    public static final class StrictString extends JsonDeserializer<String> {
        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return context.reportInputMismatch(String.class, "Expected a string JSON token");
            }
            return parser.getText();
        }
    }
}
