package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

class ReviewGateIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        data.linkToGitHub(scenario);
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

    @Autowired
    ReviewGate gate;

    @Autowired
    ReviewRequestPolicy requests;

    @Autowired
    WorkspaceRepository workspaces;

    @Autowired
    WorkspaceQueries workspaceQueries;

    @Test
    void shouldRefuseRequestedReviewsWhenTheirWorkspaceSwitchIsOff() {
        long ws = scenario.workspace().getId();
        long account = Objects.requireNonNull(scenario.account().getId());
        assertThat(requests.refusal(
                        workspaceQueries.findById(ws).orElseThrow(),
                        scenario.item().getId(),
                        account,
                        false))
                .isEmpty();
        scenario.workspace().getFeatures().setPracticeReviewRequestEnabled(false);
        workspaces.saveAndFlush(scenario.workspace());
        assertThat(requests.refusal(
                        workspaceQueries.findById(ws).orElseThrow(),
                        scenario.item().getId(),
                        account,
                        false))
                .contains(ReviewRequestReason.GATE_WITHHELD);
    }

    @Autowired
    PracticeRepository practices;

    @Test
    void storedOffModeStillAllowsACheckReview() {
        scenario.practice().setFeedbackMode(FeedbackMode.OFF);
        practices.saveAndFlush(scenario.practice());
        assertThat(gate.evaluate(
                        WorkspacePortFixtures.queries(workspaces)
                                .findById(scenario.workspace().getId())
                                .orElseThrow(),
                        snapshot(),
                        ReviewOrigin.REQUEST,
                        Set.of(),
                        Set.of(),
                        List.of()))
                .isInstanceOf(GateDecision.Run.class);
    }

    @Test
    void shouldSelectStoredPracticesBeforeRecipientSpecificModelBinding() {
        assertThat(gate.evaluate(
                        WorkspacePortFixtures.queries(workspaces)
                                .findById(scenario.workspace().getId())
                                .orElseThrow(),
                        snapshot(),
                        ReviewOrigin.REQUEST,
                        Set.of(),
                        Set.of(),
                        List.of()))
                .isInstanceOf(GateDecision.Run.class);
    }

    @Test
    void anExplicitReviewDoesNotInventAnEvent() {
        assertThat(gate.evaluate(
                        WorkspacePortFixtures.queries(workspaces)
                                .findById(scenario.workspace().getId())
                                .orElseThrow(),
                        snapshot(),
                        ReviewOrigin.BACKFILL,
                        Set.of(),
                        Set.of(),
                        List.of()))
                .isInstanceOfSatisfying(
                        GateDecision.Run.class, r -> assertThat(r.origin()).isEqualTo(ReviewOrigin.BACKFILL));
    }

    ItemSnapshot snapshot() {
        return ItemFixtures.snapshot(
                        new ItemRef(
                                scenario.workspace().getId(),
                                scenario.item().getId(),
                                scenario.item().getKind(),
                                null),
                        Map.of())
                .integration(new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1, "Test", 1L))
                .label(ItemFixtures.label()
                        .itemId(scenario.item().getId())
                        .title("Item")
                        .noun("Pull request")
                        .number(1)
                        .container("Container")
                        .integration(IntegrationKind.GITHUB)
                        .build())
                .build();
    }
}
