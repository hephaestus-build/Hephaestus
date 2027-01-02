package de.tum.cit.aet.hephaestus.accounts.identities;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Fact;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Noun;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.State;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.VisiblePlace;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderText;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderText.Detail;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ProviderReferenceTest extends BaseUnitTest {
    private static final Origin FIRST = Origin.connection(16L, IntegrationKind.GITLAB, "https://code.example:8443");
    private static final Origin OTHER = Origin.connection(17L, IntegrationKind.GITLAB, "https://else.example");
    private final JsonMapper json = new JsonMapper();

    @Test
    void shouldSendOnlyTheDiscriminatorForARefusalAndKeepPlacesShallow() {
        var refused = json.valueToTree(ProviderReference.UNAVAILABLE);
        assertThat(refused.size()).isOne();
        assertThat(refused.path("availability").asString()).isEqualTo("UNAVAILABLE");
        assertThat(json.treeToValue(refused, ProviderReference.class)).isEqualTo(ProviderReference.UNAVAILABLE);
        var item = change(FIRST, "atlas/web", "9");
        var sent = json.valueToTree(item);
        assertThat(sent.get("place").has("place")).isFalse();
        assertThat(sent.get("origin").get("host").asString()).isEqualTo("code.example:8443");
        assertThat(json.treeToValue(sent, ProviderReference.class)).isEqualTo(item);
        assertThatThrownBy(() -> new ProviderReference.Unavailable("AVAILABLE"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldStripLiveLinksFromRemovedWorkAndItsProjectionAsAPlace() {
        var removed = new Visible(
                "REMOVED",
                "3",
                "outline.document",
                FIRST,
                new Noun("document", "documents"),
                null,
                null,
                null,
                "https://private.example",
                "https://private.example/avatar",
                null,
                null,
                ProviderReference.UNAVAILABLE);
        assertThat(json.writeValueAsString(removed)).doesNotContain("private.example", "avatarUrl", "url");
        assertThat(json.writeValueAsString(removed.asPlace()))
                .doesNotContain("private.example", "avatarUrl", "url", "place");
        assertThat(json.treeToValue(json.valueToTree(removed), ProviderReference.class))
                .isEqualTo(removed);
    }

    @Test
    void shouldExpandOnlyCollidingLabelsUsingTheAuthorizedPlaceAndHost() {
        var first = change(FIRST, "atlas/web", "9");
        var second = change(FIRST, "atlas/app", "11");
        var samePath = change(OTHER, "atlas/web", "9");
        assertThat(ProviderText.list(List.of(first, first, ProviderReference.UNAVAILABLE), Detail.NUMBER))
                .containsExactly("!7", "!7", "Unavailable work");
        assertThat(ProviderText.list(List.of(first, second, samePath), Detail.NUMBER))
                .containsExactly(
                        "Fix cursor !7, atlas/web, GitLab, code.example:8443",
                        "Fix cursor !7, atlas/app, GitLab, code.example:8443",
                        "Fix cursor !7, atlas/web, GitLab, else.example");
        assertThat(ProviderText.list(
                        List.of(FIRST.person("1", "sam", null, null), OTHER.person("1", "sam", null, null)),
                        Detail.NUMBER))
                .containsExactly("sam, GitLab, code.example:8443", "sam, GitLab, else.example");
        assertThat(ProviderText.write(first, Detail.MARK)).isEqualTo("In verification");
        assertThat(ProviderText.write(first, Detail.SHORT)).isEqualTo("atlas/web!7");
        assertThat(ProviderText.write(first, Detail.NAMED)).isEqualTo("Fix cursor !7");
        assertThat(ProviderText.write(first, Detail.RICH)).endsWith("In verification, 2026-01-03T00:00:00Z, Draft");
    }

    private static Visible change(Origin source, String path, String id) {
        var place = new VisiblePlace(
                "AVAILABLE",
                id,
                "scm.repository",
                source,
                new Noun("project", "projects"),
                null,
                null,
                path,
                null,
                null,
                null,
                null);
        var state = new State("NEW_NATIVE_STATE", "In verification", Instant.parse("2026-01-03T00:00:00Z"));
        return new Visible(
                "AVAILABLE",
                id,
                "scm.pull_request",
                source,
                new Noun("merge request", "merge requests"),
                "!7",
                "Fix cursor",
                null,
                null,
                null,
                state,
                List.of(new Fact("DRAFT", "Draft")),
                place);
    }
}
