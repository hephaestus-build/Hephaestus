package de.tum.cit.aet.hephaestus.reviews.checks.dto;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PracticeStandingCheckDTOTest extends BaseUnitTest {
    @Test
    void wireUsesCanonicalItemIdentityAndOrigin() {
        var item = new ItemRefDTO(
                "9223372036854775807",
                "github.pull_request",
                "1",
                null,
                new ProviderReference.Visible(
                        "AVAILABLE",
                        "9223372036854775807",
                        "github.pull_request",
                        ProviderReference.Origin.connection(1L, IntegrationKind.GITHUB, null),
                        new ProviderReference.Noun("work", "work"),
                        "#42",
                        null,
                        "#42",
                        null,
                        null,
                        null,
                        null,
                        null));
        var dto = new PracticeStandingCheckDTO(
                UUID.randomUUID(),
                "Recorded check",
                null,
                Severity.MINOR,
                CheckOutcome.NOT_MET,
                item,
                ReviewOrigin.SCHEDULE);
        var tree = new JsonMapper().valueToTree(dto);
        assertThat(tree.path("item").path("id").asString()).isEqualTo("9223372036854775807");
        assertThat(tree.path("origin").asString()).isEqualTo("SCHEDULE");
        assertThat(tree.has("artifactId")).isFalse();
        assertThat(tree.has("agentJobId")).isFalse();
        assertThat(tree.has("deliveredFeedback")).isTrue();
        assertThat(tree.path("deliveredFeedback").isNull()).isTrue();
    }
}
