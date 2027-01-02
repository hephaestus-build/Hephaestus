package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.SettleFeedbackSendRequestDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Told;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PlanUpdates;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Who may say over HTTP whether a comment that nobody could confirm is on the work. */
class FeedbackDeliveryControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WebTestClient client;

    @Autowired
    private ItemPlans plans;

    @Autowired
    private ItemSends sends;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private ReviewIntegrationData.Scenario scenario;
    private long ws;
    private long item;

    @BeforeEach
    void setUpUnconfirmedComment() {
        scenario = monitored.of(data.scenario());
        ws = scenario.workspace().getId();
        item = scenario.item().getId();
        // The plan of work in a repository that the workspace cannot read has no reader.
        assertThat(jdbc.update("""
                UPDATE github.connected_repository SET visibility_class = 'WORKSPACE', proof_state = 'PROVEN',
                    proof_reason = 'PUBLIC_ON_PROVIDER', repository_visibility_confirmed_at = statement_timestamp(),
                    public_observation_at = statement_timestamp(), %s
                WHERE workspace_id = ?
                """.formatted(WITH_CURRENT_ACCESS), ws)).isOne();
        String author = People.person(Objects.requireNonNull(scenario.account().getId()));
        var entry = new EntryKey(UUID.randomUUID(), author, Place.WORK);
        plans.reviewCompleted(
                ws,
                item,
                UUID.randomUUID(),
                "review-1",
                "A",
                List.of(PlanUpdates.said(entry.problem(), Told.onWork(author))));
        sends.send(
                ws,
                item,
                new Send(
                        "w1",
                        Sessions.shared(item),
                        Intent.Kind.TELL,
                        List.of(entry),
                        List.of(),
                        plans.picture(ws, item).n(),
                        "The nightly job has no error path.",
                        List.of(),
                        Map.of(entry, "The nightly job"),
                        Set.of()));
        sends.attempt(ws, item, "w1");
        sends.uncertain(ws, item, "w1");
    }

    @Test
    void shouldRefuseAnotherMemberAndAStrangerAndChangeNothing() {
        var before = plans.picture(ws, item);
        assertThat(sends.hold(ws, item, "w1").orElseThrow().state()).isEqualTo(Intent.State.UNCERTAIN);

        settle(Objects.requireNonNull(data.member(ws).getId()))
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        settle(Objects.requireNonNull(persistAccount("Stranger").getId()))
                .expectStatus()
                .is4xxClientError()
                .expectBody(Void.class);

        assertThat(sends.hold(ws, item, "w1").orElseThrow().state()).isEqualTo(Intent.State.UNCERTAIN);
        assertThat(sends.settled(ws, item)).isEmpty();
        assertThat(plans.picture(ws, item)).isEqualTo(before);
    }

    @Test
    void shouldTakeTheAnswerOfTheAuthor() {
        settle(Objects.requireNonNull(scenario.account().getId()))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(sends.hold(ws, item, "w1").orElseThrow().state()).isEqualTo(Intent.State.CONFIRMED);
    }

    /** The comment is not confirmed, so the author gets no removal, and nobody else learns that. */
    @Test
    void shouldTakeTheRequestForARemovalFromTheAuthorOnly() {
        remove(Objects.requireNonNull(data.member(ws).getId()))
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        remove(Objects.requireNonNull(scenario.account().getId()))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec remove(long account) {
        return client.put()
                .uri(
                        "/workspaces/{slug}/practices/items/{item}/feedback-deliveries/sends/{key}/removal",
                        scenario.workspace().getWorkspaceSlug(),
                        item,
                        "w1")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
    }

    private WebTestClient.ResponseSpec settle(long account) {
        return client.put()
                .uri(
                        "/workspaces/{slug}/practices/items/{item}/feedback-deliveries/sends/{key}/posted",
                        scenario.workspace().getWorkspaceSlug(),
                        item,
                        "w1")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .bodyValue(new SettleFeedbackSendRequestDTO(true))
                .exchange();
    }
}
