package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractResultAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCause;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The session of a work item asks for another look, from the call at the door to the recorded review. */
@TestPropertySource(
        properties = {
            "hephaestus.runtime.url=http://runtime.invalid",
            "hephaestus.runtime.token=test-runtime-credential-that-is-not-real",
            "hephaestus.runtime.port=0"
        })
class AnotherLookIntegrationTest extends AbstractResultAdmissionIntegrationTest {
    private static final String QUESTION = "Is the retry safe to repeat?";

    @MockitoBean
    private RuntimeClient client;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    private RuntimeController door;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper json;

    private Scenario scenario;
    private long workspace;
    private long item;
    private long author;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = monitored.of(data.scenario());
        workspace = scenario.workspace().getId();
        item = scenario.item().getId();
        author = Objects.requireNonNull(scenario.account().getId());
        jdbc.update("UPDATE account SET ai_choice='CLOUD', ai_choice_at=now() WHERE id=?", author);
        when(budget.canRequest(workspace)).thenReturn(true);
        when(models.models(eq(workspace), anyList()))
                .thenReturn(List.of(new BoundModelSlot(
                        "review",
                        ModelKind.CHAT,
                        new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of()))));
    }

    @Test
    void shouldRecordOneReviewForTheQuestionOfTheItemsSession() throws IOException {
        var asked = ask("call-1", null, QUESTION);

        var id = asked.at("/value/review").asString("");
        var review =
                reviews.findByIdAndWorkspaceId(UUID.fromString(id), workspace).orElseThrow();
        assertThat(review.getItemId()).isEqualTo(item);
        assertThat(review.getQuestion()).isEqualTo(QUESTION);
        assertThat(review.getRequestedById()).as("no person asked").isNull();
        assertThat(review.cause()).isEqualTo(new ReviewCause(ReviewCause.Source.SESSION, "work:" + item, "message-1"));
        assertThat(review.getStatus()).isEqualTo(ReviewStatus.QUEUED);

        assertThat(ask("call-1", null, QUESTION)).as("the same call").isEqualTo(asked);
        assertThat(ask("call-2", review.getItemVersion(), QUESTION))
                .as("the same question while the review waits")
                .isEqualTo(asked);
        assertThat(all()).hasSize(1);
    }

    @Test
    void shouldFindTheReviewOfALostAnswerAfterTheItemChanged() throws IOException {
        var asked = ask("call-1", null, QUESTION);
        jdbc.update(
                "UPDATE issue SET head_ref_oid=? WHERE id=?",
                "c".repeat(40),
                scenario.item().getSourceId());

        assertThat(ask("call-1", null, QUESTION)).isEqualTo(asked);
        assertThat(ask("call-2", all().getFirst().getItemVersion(), "Is the new helper used?")
                        .at("/value/refused")
                        .asString(""))
                .as("a question about the revision before")
                .startsWith("The item has a newer revision");
        assertThat(all()).hasSize(1);
    }

    @Test
    void shouldEndAfterTheLooksOfOneRevision() throws IOException {
        for (int look = 1; look <= 3; look++)
            assertThat(ask("call-" + look, null, "Question " + look)
                            .at("/value/review")
                            .asString(""))
                    .isNotEmpty();

        assertThat(ask("call-4", null, "Question 4").at("/value/refused").asString(""))
                .startsWith("Hephaestus already took 3 looks at this revision.");
        assertThat(all()).hasSize(3);
    }

    @Test
    void shouldRefuseAnItemOfAnotherWorkspace() throws IOException {
        var elsewhere = monitored.of(data.scenario());

        assertThat(ask(elsewhere.item().getId(), "call-1", null, QUESTION)
                        .path("reason")
                        .asString(""))
                .isEqualTo("denied");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review", Long.class))
                .isZero();
    }

    @Test
    void shouldReadNothingOfAPersonWhoChoseNoAi() throws IOException {
        jdbc.update("UPDATE account SET ai_choice='NO_AI', ai_choice_at=now() WHERE id=?", author);

        var asked = ask("call-1", null, QUESTION);

        // The answer to the session does not tell the choice.
        assertThat(asked.at("/value/review").asString("")).isNotEmpty();
        assertThat(all())
                .singleElement()
                .satisfies(review -> assertThat(review.getStatus()).isEqualTo(ReviewStatus.PARTIAL));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM review_assignment", Long.class))
                .as("no run reads the work")
                .isZero();
    }

    private List<Review> all() {
        return reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(workspace, item);
    }

    private JsonNode ask(String key, @Nullable String revision, String question) throws IOException {
        return ask(item, key, revision, question);
    }

    /** One call of the session {@code work:<item>}, as the runtime sends it. */
    private JsonNode ask(long item, String key, @Nullable String revision, String question) throws IOException {
        var session = "work:" + item;
        var envelope =
                json.createObjectNode().put("op", "review").put("key", key).put("workspace", Long.toString(workspace));
        var body = envelope.putObject("body")
                .put("key", key)
                .put("item", Long.toString(item))
                .put("question", question);
        if (revision != null) body.put("revision", revision);
        body.putObject("owner").put("kind", "session").put("address", session);
        body.putObject("cause")
                .put("source", "person")
                .put("id", Long.toString(author))
                .put("at", "2026-12-30T12:00:00Z")
                .put("root", "message-1");
        var request = new MockHttpServletRequest();
        request.addHeader("X-Runtime-Workspace", Long.toString(workspace));
        request.addHeader("X-Runtime-Owner", "session:" + session);
        request.addHeader("X-Runtime-Principal", "system");
        request.addHeader("X-Runtime-Audience", "OPERATIONAL");
        request.addHeader("X-Runtime-Generation", "1");
        request.setContent(json.writeValueAsString(envelope).getBytes(StandardCharsets.UTF_8));
        return door.invoke("review", request);
    }
}
