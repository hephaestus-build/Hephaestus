package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Work;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The messages on a pull request of GitHub or a merge request of GitLab, each from the tables of its tool. */
class GeneralReviewCommentContentSourceIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private GeneralReviewCommentContentSource source;

    @Autowired
    private UserRepository users;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private TransactionTemplate transactions;

    private long workspaceId;

    @BeforeEach
    void createAWorkspace() {
        workspaceId = Objects.requireNonNull(workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("comments-" + UUID.randomUUID()))
                .getId());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldStageTheMessagesOfOneChangeOldestFirstWithTheirAuthors(IdentityProviderType tool) {
        var provider =
                providers.saveAndFlush(new IdentityProvider(tool, "https://" + UUID.randomUUID() + ".example.com"));
        var place = place(provider);
        var change = StoredWorkFixtures.work(jdbc, place, true, 12, "The change", null);
        var neighbour = StoredWorkFixtures.work(jdbc, place, true, 13, "Another change", null);
        long reviewer = user("reviewer-a", provider);
        long author = user("contributor-b", provider);
        // The newest is stored first, so the order can only come from the capture.
        message(change, author, "addressed the feedback", "11:00");
        message(change, reviewer, "this branch is always taken", "10:00");
        message(change, reviewer, "   ", "09:30");
        message(change, reviewer, "<!-- hephaestus:practice-review:abc --> 2 gaps to fix", "09:00");
        message(neighbour, reviewer, "on a different change", "10:00");

        assertThat(comments(change).valueStream().toList())
                .extracting(comment -> comment.path("author").asString()
                        + ": "
                        + comment.path("body").asString())
                .containsExactly(
                        "reviewer-a: <!-- hephaestus:practice-review:abc --> 2 gaps to fix",
                        "reviewer-a: this branch is always taken",
                        "contributor-b: addressed the feedback");
        assertThat(comments(change).get(0).path("quotesHephaestusMarker").asBoolean())
                .isTrue();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldStageNothingOfADeletedChangeUntilTheToolShowsItAgain(IdentityProviderType tool) {
        var provider =
                providers.saveAndFlush(new IdentityProvider(tool, "https://" + UUID.randomUUID() + ".example.com"));
        var change = StoredWorkFixtures.work(jdbc, place(provider), true, 15, "The change", null);
        message(change, user("reviewer", provider), "Retained discussion", "10:00");
        fixtureRows.update("UPDATE " + change.table() + " SET deleted_at = now() WHERE id = ?", change.id());

        var captured = capture(change);
        assertThat(captured.files()).isEmpty();
        assertThat(List.copyOf(captured.stateOverrides().values()))
                .containsExactly(new SourceCaptureState.Unavailable(SourceAbsenceReason.NOT_FOUND));

        fixtureRows.update("UPDATE " + change.table() + " SET deleted_at = NULL WHERE id = ?", change.id());
        assertThat(comments(change).get(0).path("body").asString()).isEqualTo("Retained discussion");
    }

    private Place place(IdentityProvider provider) {
        return StoredWorkFixtures.place(jdbc, provider, "acme/repo", 1L, "PUBLIC");
    }

    private long user(String login, IdentityProvider provider) {
        return Objects.requireNonNull(users.saveAndFlush(TestUserFactory.createUser(
                        ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), login, provider))
                .getId());
    }

    private void message(Work change, long authorId, String body, String hourMinute) {
        StoredWorkFixtures.message(jdbc, change, authorId, body, Instant.parse("2026-06-01T" + hourMinute + ":00Z"));
    }

    private JsonNode comments(Work change) {
        var file = capture(change).files().get("context/general_comments.json");
        return mapper.readTree(Objects.requireNonNull(file)).path("comments");
    }

    private CaptureContribution capture(Work change) {
        var metadata = mapper.createObjectNode().put("pull_request_id", change.id());
        // The product captures an item in one transaction.
        return Objects.requireNonNull(transactions.execute(status ->
                source.capture(ScmCaptureFixtures.context(metadata, workspaceId, false), source.sourceKinds())));
    }
}
