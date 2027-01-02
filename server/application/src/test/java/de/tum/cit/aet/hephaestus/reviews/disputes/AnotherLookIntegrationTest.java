package de.tum.cit.aet.hephaestus.reviews.disputes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook.Answer;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCause;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.AbstractCheckAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The session of a work item asks for another look, up to the recorded review. */
class AnotherLookIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    private static final String QUESTION = "Is the retry safe to repeat?";

    @Autowired
    private AnotherLook looks;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private Scenario scenario;
    private long workspace;
    private long item;
    private long author;

    @BeforeEach
    void setUp() {
        reviews = fixtureSql.asWorkspaceCaller(reviews);
        scenario = monitored.of(data.scenario());
        workspace = scenario.workspace().getId();
        item = scenario.item().getId();
        author = Objects.requireNonNull(scenario.account().getId());
        fixtureRows.update("UPDATE account SET ai_choice='CLOUD', ai_choice_at=now() WHERE id=?", author);
        data.turnOnAWorkflow(workspace);
        when(budget.canRequest(workspace)).thenReturn(true);
        when(models.models(eq(workspace), anyList()))
                .thenReturn(List.of(new BoundModelSlot(
                        "review",
                        ModelKind.CHAT,
                        new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of()))));
    }

    @Test
    void shouldRecordOneReviewForTheQuestionOfTheItemsSession() {
        var asked = ask("call-1", null, QUESTION);

        var review =
                reviews.findByIdAndWorkspaceId(asked(asked).review(), workspace).orElseThrow();
        assertThat(review.getItemId()).isEqualTo(item);
        assertThat(review.getQuestion()).isEqualTo(QUESTION);
        assertThat(review.getRequestedById()).as("no person asked").isNull();
        assertThat(review.cause())
                .isEqualTo(new ReviewCause(ReviewCause.Source.SESSION, "shared:" + item, "message-1"));
        assertThat(review.getStatus()).isEqualTo(ReviewStatus.QUEUED);

        assertThat(ask("call-1", null, QUESTION)).as("the same call").isEqualTo(asked);
        assertThat(ask("call-2", review.getItemVersion(), QUESTION))
                .as("the same question while the review waits")
                .isEqualTo(asked);
        assertThat(all()).hasSize(1);
    }

    @Test
    void shouldFindTheReviewOfALostAnswerAfterTheItemChanged() {
        var asked = ask("call-1", null, QUESTION);
        fixtureRows.update(
                "UPDATE github.pull_request SET head_sha=? WHERE id=?",
                "c".repeat(40),
                StoredWorkFixtures.mirrorId(jdbc, workspace, scenario.item().getId()));

        assertThat(ask("call-1", null, QUESTION)).isEqualTo(asked);
        assertThat(refusal(ask("call-2", all().getFirst().getItemVersion(), "Is the new helper used?")))
                .as("a question about the revision before")
                .startsWith("The item has a newer revision");
        assertThat(all()).hasSize(1);
    }

    @Test
    void shouldEndAfterTheLooksOfOneRevision() {
        for (int look = 1; look <= 3; look++) asked(ask("call-" + look, null, "Question " + look));

        assertThat(refusal(ask("call-4", null, "Question 4")))
                .startsWith("Hephaestus already took 3 looks at this revision.");
        assertThat(all()).hasSize(3);
    }

    @Test
    void shouldRefuseAnItemOfAnotherWorkspace() {
        var elsewhere = monitored.of(data.scenario());

        long other = elsewhere.item().getId();
        assertThatThrownBy(() -> ask(other, "call-1", null, QUESTION)).isInstanceOf(SecurityException.class);
        for (long place : List.of(workspace, elsewhere.workspace().getId()))
            assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(place, other))
                    .isEmpty();
    }

    @Test
    void shouldReadNothingOfAPersonWhoChoseNoAi() {
        fixtureRows.update("UPDATE account SET ai_choice='NO_AI', ai_choice_at=now() WHERE id=?", author);

        var asked = ask("call-1", null, QUESTION);

        // The answer to the session does not tell the choice.
        asked(asked);
        assertThat(all())
                .singleElement()
                .satisfies(review -> assertThat(review.getStatus()).isEqualTo(ReviewStatus.PARTIAL));
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT count(*) FROM review_assignment WHERE workspace_id=?", Long.class, workspace))
                .as("no run reads the work")
                .isZero();
    }

    /** Nobody can say whose words a question repeats, so every question of this time goes. */
    @Test
    void shouldEraseTheQuestionsThatSessionsAskedInThisTime() {
        var erased = running(ask("call-1", null, QUESTION));
        var before = running(ask("call-2", null, "Is the old helper used?"));
        var ofAPerson = running(ask("call-3", null, "Did I answer the comment?"));
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("UPDATE review SET created_at=now()-interval '2 days' WHERE id=?", before);
        owner.update("UPDATE review SET cause_source='PERSON',requested_by_id=? WHERE id=?", author, ofAPerson);
        var now = Instant.now();

        looks.eraseQuestions(workspace, now.minus(Duration.ofDays(1)), now.plusSeconds(60));

        assertThat(kept(erased)).isEqualTo(new Kept(null, "CANCELLED", false, List.of("deleted", "deleted"), 0));
        var untouched = List.of("ready", "ready");
        assertThat(kept(before)).isEqualTo(new Kept("Is the old helper used?", "RUNNING", true, untouched, 1));
        assertThat(kept(ofAPerson)).isEqualTo(new Kept("Did I answer the comment?", "RUNNING", true, untouched, 1));

        // The event of an erasure can arrive again.
        looks.eraseQuestions(workspace, now.minus(Duration.ofDays(1)), now.plusSeconds(60));
        assertThat(kept(erased).copies()).containsOnly("deleted");
    }

    @Test
    void shouldEndAReviewThatHasNotStartedWithItsQuestion() {
        var review = asked(ask("call-1", null, QUESTION)).review();

        looks.eraseQuestions(
                workspace, Instant.now().minusSeconds(3600), Instant.now().plusSeconds(60));

        assertThat(all()).singleElement().satisfies(stored -> {
            assertThat(stored.getId()).isEqualTo(review);
            assertThat(stored.getQuestion()).isNull();
            assertThat(stored.getStatus()).isEqualTo(ReviewStatus.CANCELLED);
        });
    }

    /** What a review and its run hold: the states of the pinned work and of the text of a step, and the recorded steps. */
    private record Kept(@Nullable String question, String status, boolean pinned, List<String> copies, int steps) {}

    private static Kept kept(UUID review) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        """
                        SELECT v.question,v.status,v.runtime_pin IS NOT NULL,
                          (SELECT string_agg(a.state,',') FROM artifact a WHERE a.request_key LIKE v.id || ':%'),
                          (SELECT count(*) FROM run_event e JOIN review_assignment r USING (workspace_id,run_id)
                           WHERE r.review_id=v.id)
                        FROM review v WHERE v.id=?
                        """,
                        (row, number) -> new Kept(
                                row.getString(1),
                                row.getString(2),
                                row.getBoolean(3),
                                List.of(row.getString(4).split(",")),
                                row.getInt(5)),
                        review));
    }

    /** The review has begun: its run has pinned work, the text of one step, and one recorded step. */
    private UUID running(Answer answer) {
        var review = asked(answer).review();
        var owner = PostgreSQLTestContainer.ownerJdbc();
        for (var copy : Map.of(review, "pin", UUID.randomUUID(), "step").entrySet())
            owner.update("""
                    INSERT INTO artifact(organization_id,workspace_id,id,review_id,request_key,state,created_at,expires_at,
                        object_version,object_key,metadata)
                    SELECT organization_id,id,?,?,?,'ready',now(),now()+interval '1 day','1',decode(repeat('00',65),'hex'),'{}'
                    FROM workspace WHERE id=?
                    """, copy.getKey(), review, review + ":" + copy.getValue(), workspace);
        owner.update("UPDATE review SET status='RUNNING',runtime_pin='{}',runtime_manifest_id=id WHERE id=?", review);
        owner.update("""
                INSERT INTO run_event(workspace_id,run_id,position,digest,event)
                SELECT workspace_id,run_id,1,repeat('a',64),'{"kind":"progress"}' FROM review_assignment
                WHERE review_id=?
                """, review);
        return review;
    }

    private List<Review> all() {
        return reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(workspace, item);
    }

    private Answer ask(String key, @Nullable String revision, String question) {
        return ask(item, key, revision, question);
    }

    private Answer ask(long item, String key, @Nullable String revision, String question) {
        return OrganizationJobs.workspace(workspace)
                .call(() -> looks.request(
                        new AnotherLook.Look(
                                workspace,
                                item,
                                "shared:" + item,
                                key,
                                revision == null
                                        ? null
                                        : new AnotherLook.Revision.Reviewed(new ItemVersion(revision, null)),
                                question,
                                "message-1"),
                        () -> true));
    }

    private static Answer.Asked asked(Answer answer) {
        assertThat(answer).isInstanceOf(Answer.Asked.class);
        return (Answer.Asked) answer;
    }

    private static String refusal(Answer answer) {
        assertThat(answer).isInstanceOf(Answer.Refused.class);
        return ((Answer.Refused) answer).reason();
    }
}
