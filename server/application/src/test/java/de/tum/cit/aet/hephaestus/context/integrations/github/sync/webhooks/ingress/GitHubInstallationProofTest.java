package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks.ingress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubInstallationAction;
import de.tum.cit.aet.hephaestus.context.sync.inbox.PayloadParsingException;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEvent;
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
    void carriesTheParsedRenameOnlyForAConnection() {
        var event = delivery("https://github.com", CONTENT);
        var verified = Objects.requireNonNull(proof.prove(5L, event));
        assertThat(verified.action()).isEqualTo(GitHubInstallationAction.InstallationTarget.RENAMED);
        assertThat(verified.renamed()).isTrue();
        assertThat(verified.content()).isEqualTo(CONTENT);
        assertThat(verified.payload().path("account").path("id").asLong()).isEqualTo(9);
        assertThat(verified.toString()).doesNotContain("example", "ReNaMeD");
        assertThat(proof.prove(null, event)).isNull();
        assertThat(proof.prove(5L, delivery("https://elsewhere.example", CONTENT)))
                .isNull();
        assertThat(proof.owns("github.org.repo.issues")).isFalse();
    }

    @Test
    void rejectsMalformedContentOrADifferentControlActionOnReplay() {
        for (String invalid : List.of("{", CONTENT.replace("ReNaMeD", "deleted"), CONTENT.replace("12", "0"))) {
            var event = delivery("https://github.com", invalid);
            assertThatThrownBy(() -> proof.prove(5L, event)).isInstanceOf(PayloadParsingException.class);
        }
    }

    private static ProviderEvent delivery(String server, String content) {
        return new ProviderEvent(
                SUBJECT,
                new ProviderEvent.Details(4L, server, null, List.of(), Map.of(), 11L),
                content.getBytes(StandardCharsets.UTF_8),
                Instant.EPOCH);
    }
}
