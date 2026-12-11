package com.example.budget;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.json.JsonMapper;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReserveRequestTest {
    private final JsonMapper json = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();

    @ParameterizedTest
    @ValueSource(strings = {"1.0", "1.5", "\"1\"", "true", "9223372036854775808"})
    void rejectsAmountCoercionAndOverflow(String value) {
        assertThatThrownBy(() -> parse("id", value)).isInstanceOf(JsonProcessingException.class);
    }

    @Test
    void validatesIdsAndPositiveAmount() throws Exception {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertThat(validator.validate(parse("safe-ID_01", "9223372036854775807"))).isEmpty();
            assertThat(validator.validate(parse(" ", "0"))).hasSize(2);
            assertThat(validator.validate(parse("id", "null"))).hasSize(1);
        }
    }

    private ReserveRequest parse(String id, String amount) throws Exception {
        return json.readValue("""
                {"reservation_id":"%s","campaign_id":"camp-1","amount_cents":%s}
                """.formatted(id, amount), ReserveRequest.class);
    }
}
