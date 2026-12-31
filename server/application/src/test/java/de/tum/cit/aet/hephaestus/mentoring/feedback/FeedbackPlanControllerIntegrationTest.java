package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.SettleFeedbackSendRequestDTO;
import de.tum.cit.aet.hephaestus.mentoring.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans.Result;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.mentoring.together.People;
import de.tum.cit.aet.hephaestus.mentoring.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.together.Sessions;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Who may say over HTTP whether a comment that nobody could confirm is on the work. */
class FeedbackPlanControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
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

    private ReviewIntegrationData.Scenario scenario;
    private long ws;
    private long item;

    @BeforeEach
    void setUpUnconfirmedComment() {
        scenario = monitored.of(data.scenario());
        ws = scenario.workspace().getId();
        item = scenario.item().getId();
        String author = People.person(Objects.requireNonNull(scenario.account().getId()));
        var entry = new EntryKey(UUID.randomUUID(), author, Place.WORK);
        plans.reviewCompleted(
                ws,
                item,
                "review-1",
                "A",
                List.of(new Result(entry.problem(), List.of(author), true, false, false, null, List.of("nightly"))));
        sends.send(
                ws,
                item,
                new Send(
                        "w1",
                        Sessions.work(item),
                        Intent.Kind.TELL,
                        List.of(entry),
                        List.of(),
                        plans.picture(ws, item).n(),
                        "The nightly job has no error path.",
                        List.of(),
                        Map.of()));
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

    private WebTestClient.ResponseSpec settle(long account) {
        return client.put()
                .uri(
                        "/workspaces/{slug}/practices/items/{item}/feedback-plan/sends/{key}/posted",
                        scenario.workspace().getWorkspaceSlug(),
                        item,
                        "w1")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .bodyValue(new SettleFeedbackSendRequestDTO(true))
                .exchange();
    }
}
