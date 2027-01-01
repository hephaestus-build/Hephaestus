package de.tum.cit.aet.hephaestus.connections.integrations.github.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.inbox.PayloadParsingException;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubInstallationAction;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class GitHubInstallationProofTest extends BaseUnitTest {
    private static final String SUBJECT = "github.?.?.installation_target";
    private static final String CONTENT = """
        {"action":"ReNaMeD","installation":{"id":12},"target_type":"Organization","account":{"id":9,"login":"example"}}
        """;
    private final GitHubInstallationProof proof = new GitHubInstallationProof(new ObjectMapper());

    @Test
    void carriesTheParsedRenameOnlyForTheSystemDelivery() {
        var event = delivery("https://github.com", CONTENT);
        var verified = Objects.requireNonNull(proof.prove(null, event));
        assertThat(verified.action()).isEqualTo(GitHubInstallationAction.InstallationTarget.RENAMED);
        assertThat(verified.renamed()).isTrue();
        assertThat(verified.content()).isEqualTo(CONTENT);
        assertThat(verified.payload().path("account").path("id").asLong()).isEqualTo(9);
        assertThat(verified.toString()).doesNotContain("example", "ReNaMeD");
        assertThat(proof.prove(5L, event)).isNull();
        assertThat(proof.prove(null, delivery("https://elsewhere.example", CONTENT)))
                .isNull();
        assertThat(proof.owns("github.org.repo.issues")).isFalse();
    }

    @Test
    void rejectsMalformedContentOrADifferentControlActionOnReplay() {
        for (String invalid : List.of("{", CONTENT.replace("ReNaMeD", "deleted"), CONTENT.replace("12", "0"))) {
            var event = delivery("https://github.com", invalid);
            assertThatThrownBy(() -> proof.prove(null, event)).isInstanceOf(PayloadParsingException.class);
        }
    }

    private static ProviderEvent delivery(String server, String content) {
        return new ProviderEvent(
                SUBJECT,
                new ProviderEvent.Details(null, server, null, List.of(), Map.of(), null),
                content.getBytes(StandardCharsets.UTF_8),
                Instant.EPOCH);
    }
}
