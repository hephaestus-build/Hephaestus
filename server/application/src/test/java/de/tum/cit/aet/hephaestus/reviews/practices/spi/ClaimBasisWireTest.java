package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.json.JsonMapper;

/** The values that a client reads in a basis's `type` are the ones the server writes. */
@Tag("unit")
class ClaimBasisWireTest {

    private static final Map<String, ClaimBasis> BASES = Map.of(
            "introduced", new IntroducedBasis(3, "It adds the call."),
            "worsened", new WorsenedBasis(2, 3, "It adds a second call."),
            "duty", new DutyBasis("Check the result.", 1, "It skips the check."),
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

    @Test
    void shouldMapEachWireValueToItsSchemaInThePublishedSpecification() throws IOException {
        Object data = new Yaml().load(Files.readString(Path.of("..", "openapi.yaml")));
        var discriminator = JsonMapper.shared()
                .valueToTree(data)
                .path("components")
                .path("schemas")
                .path("ClaimBasis")
                .path("discriminator");

        assertThat(discriminator.path("propertyName").asString()).isEqualTo("type");
        Map<String, String> mapping = new HashMap<>();
        discriminator
                .path("mapping")
                .properties()
                .forEach(entry -> mapping.put(entry.getKey(), entry.getValue().asString()));
        assertThat(mapping)
                .containsOnly(
                        Map.entry("introduced", "#/components/schemas/IntroducedBasis"),
                        Map.entry("worsened", "#/components/schemas/WorsenedBasis"),
                        Map.entry("duty", "#/components/schemas/DutyBasis"),
                        Map.entry("state", "#/components/schemas/StateBasis"));
    }
}
