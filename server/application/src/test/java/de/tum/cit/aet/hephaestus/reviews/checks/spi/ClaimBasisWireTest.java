package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** A stored basis names its kind in `type`. */
@Tag("unit")
class ClaimBasisWireTest {

    private static final Map<String, ClaimBasis> BASES = Map.of(
            "introduced", new IntroducedBasis(3, "It adds the call."),
            "worsened", new WorsenedBasis(2, 3, "It adds a second call."),
            "duty", new DutyBasis("Check the check.", 1, "It skips the check."),
            "state", new StateBasis("The file already has the call."));

    @Test
    void shouldWriteTheJacksonTypeNameOfEachBasis() {
        var mapper = new JsonMapper();
        BASES.forEach((name, basis) -> assertThat(mapper.readTree(mapper.writeValueAsString(basis))
                        .path("type")
                        .asString())
                .as(basis.getClass().getSimpleName())
                .isEqualTo(name));
    }
}
