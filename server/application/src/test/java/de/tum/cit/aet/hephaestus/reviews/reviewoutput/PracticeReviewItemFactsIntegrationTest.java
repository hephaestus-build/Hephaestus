package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;

class PracticeReviewItemFactsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    IdentityProviderRepository providers;

    @Autowired
    ConnectionRepository connections;

    @Autowired
    ItemIndexService index;

    @Autowired
    ScmItemService sources;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    @Test
    void shouldListOnlyWorkspaceItemsAndApplyTheKindFilter() {
        data.scenario();
        get("/practices/items?itemKind=scm.pull_request")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].id")
                .isEqualTo(scenario.item().getId().toString());
        get("/practices/items?itemKind=scm.repository")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0)
                .jsonPath("$.content.length()")
                .isEqualTo(0);
    }

    @Test
    void itemReferenceUsesTheCanonicalId() {
        get("/practices/items/" + scenario.item().getId() + "/trace")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.item.id")
                .isEqualTo(scenario.item().getId().toString())
                .jsonPath("$.item.kind")
                .isEqualTo("scm.pull_request");
    }

    @Test
    void foreignItemCannotExposeItsFacts() {
        var other = data.scenario();
        get("/practices/items/" + other.item().getId() + "/facts")
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepFactsUnknownUntilTheRetainedPullRequestVersionIsAvailable(IdentityProviderType type) {
        String origin = type == IdentityProviderType.GITHUB ? "https://github.com" : "https://gitlab.example.test";
        var provider = providers
                .findByTypeAndServerUrl(type, origin)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, origin)));
        ConnectionConfig config = type == IdentityProviderType.GITHUB
                ? new GitHubAppConfig(123L, null)
                : new GitLabConfig(origin, 42L, null);
        var connection = new Connection(
                scenario.workspace().getId(), Objects.requireNonNull(IntegrationKind.of(provider.getType())), config);

        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        long workspaceId = scenario.workspace().getId();
        var place = StoredWorkFixtures.place(
                jdbc,
                provider,
                scenario.workspace().getWorkspaceSlug() + "/pilot",
                scenario.item().getId(),
                "PUBLIC");
        StoredWorkFixtures.connect(jdbc, workspaceId, connection.getId(), place);
        var pull = StoredWorkFixtures.work(jdbc, place, true, 7, "Retained pilot work", null);
        jdbc.update("UPDATE " + pull.table() + " SET base_sha = NULL WHERE id = ?", pull.id());
        var parent = index.importRoot(
                new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, place.id(), null), connection.getId());
        var item =
                index.upsert(new ItemRegistration(workspaceId, ScmItemEvents.PULL_REQUEST, pull.id(), parent.itemId()));
        String path = "/practices/items/" + item.itemId() + "/facts";
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.item.id")
                .isEqualTo(Long.toString(item.itemId()))
                .jsonPath("$.facts.length()")
                .isEqualTo(0);
        assertThatThrownBy(() -> sources.pin(item, null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
        jdbc.update("UPDATE " + pull.table() + " SET base_sha = ? WHERE id = ?", "b".repeat(40), pull.id());
        get(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.facts[?(@.name == 'state')].value")
                .isEqualTo("OPEN")
                .jsonPath("$.facts[?(@.name == 'baseBranch')].value")
                .isEqualTo("main");
    }
}
