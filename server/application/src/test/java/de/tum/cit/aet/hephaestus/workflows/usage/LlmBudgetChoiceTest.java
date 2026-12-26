package de.tum.cit.aet.hephaestus.workflows.usage;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.workspaces.spi.LlmBudgetOrigin;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("unit")
class LlmBudgetChoiceTest {

    /**
     * An amount wins over an origin: the previous release writes only the amount, so a row can keep the origin of an
     * earlier no limit beside it.
     */
    @ParameterizedTest(name = "{0} with {1} is {2}")
    @CsvSource(
            nullValues = "null",
            value = {
                "12.00, null, LIMIT",
                "0.00, null, LIMIT",
                "12.00, UPGRADE, LIMIT",
                "12.00, ADMIN, LIMIT",
                "null, ADMIN, NO_LIMIT",
                "null, UPGRADE, NO_LIMIT_NOT_CHOSEN_BY_PERSON",
                "null, null, NOT_CHOSEN"
            })
    void shouldReadTheChoiceFromTheAmountFirstThenTheOrigin(
            @Nullable BigDecimal amountUsd, @Nullable LlmBudgetOrigin origin, LlmBudgetChoice expected) {
        assertThat(LlmBudgetChoice.of(amountUsd, origin)).isEqualTo(expected);
    }
}
