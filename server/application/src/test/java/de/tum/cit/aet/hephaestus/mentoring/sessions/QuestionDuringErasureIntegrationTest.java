package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.evidence.ItemsErased;
import de.tum.cit.aet.hephaestus.context.evidence.PersonWorkErased;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionWoken;
import de.tum.cit.aet.hephaestus.mentoring.sessions.ToolDisconnects.ForgetLooks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.runs.AbstractCheckAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** A shared session asks for another look while an erasure ends what the sessions wrote. */
class QuestionDuringErasureIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    /** The erasures that end the questions of the sessions. */
    private enum Erasure {
        PERSON,
        DELETED_SOURCE,
        SOURCE_OF_A_LOOK
    }

    @Autowired
    private WorkCallbacks works;

    @Autowired
    private ToolDisconnects disconnects;

    @Autowired
    private SessionWakes wakes;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private RuntimeClient sessions;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    private ObjectMapper json;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    /** Runs once, after the server has read the item and before it stores the review. */
    private final AtomicReference<Runnable> beforeTheReview =
            new AtomicReference<>(QuestionDuringErasureIntegrationTest::nothing);
    /** Runs once, when the session hears of the erasure. */
    private final AtomicReference<Runnable> whenTold =
            new AtomicReference<>(QuestionDuringErasureIntegrationTest::nothing);

    private Scenario scenario;
    private long workspace;
    private long item;
    private volatile boolean waits = true;

    @BeforeEach
    void startTheSession() {
        scenario = monitored.of(data.scenario());
        workspace = scenario.workspace().getId();
        item = scenario.item().getId();
        owner.update(
                "UPDATE account SET ai_choice='CLOUD', ai_choice_at=now() WHERE id=?",
                scenario.account().getId());
        owner.update("INSERT INTO session(address,workspace_id) VALUES (?,?)", "shared:" + item, workspace);
        data.turnOnAWorkflow(workspace);
        when(budget.canRequest(workspace)).thenReturn(true);
        when(models.models(eq(workspace), anyList()))
                .thenReturn(List.of(new BoundModelSlot(
                        "review",
                        ModelKind.CHAT,
                        new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of()))));
        doAnswer(call -> {
                    beforeTheReview
                            .getAndSet(QuestionDuringErasureIntegrationTest::nothing)
                            .run();
                    return call.callRealMethod();
                })
                .when(productItems)
                .hold(any(), any());
        doAnswer(call -> {
                    whenTold.getAndSet(QuestionDuringErasureIntegrationTest::nothing)
                            .run();
                    return json.readTree("{\"ok\":true,\"value\":{\"position\":1}}");
                })
                .when(sessions)
                .post(eq("event"), anyLong(), any(), any(), any(), any());
        doAnswer(call -> json.readTree("""
                        {"ok":true,"value":{"position":1,"page":{"state":"available","value":%s}}}
                        """.formatted(waits)))
                .when(sessions)
                .post(eq("inspect"), anyLong(), any(), any(), any(), any());
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @EnumSource
    void shouldStoreNoQuestionThatAnErasureOvertakes(Erasure erasure) {
        beforeTheReview.set(() -> erase(erasure));

        assertThat(ask("call-1").path("refused").asString("")).startsWith("Something that this question can rest on");
        assertThat(questions()).as("nothing is stored").isEmpty();

        assertThat(ask("call-1").has("review"))
                .as("the same call after the erasure")
                .isTrue();
        assertThat(questions()).containsExactly("Is the retry safe?");
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @EnumSource
    void shouldEraseTheQuestionThatIsStoredWhileTheSessionHearsOfTheErasure(Erasure erasure) {
        whenTold.set(() -> assertThat(ask("call-1").has("review")).isTrue());

        erase(erasure);

        assertThat(questions()).as("one review without its question").containsExactly("");
    }

    /** The session ended the turn before the server took up its call, so the row of the session is the same all along. */
    @UnboundEntryPoint
    @Test
    void shouldStoreNoQuestionThatTheSessionNoLongerAsks() {
        waits = false;

        assertThat(ask("call-1").has("refused")).isTrue();
        assertThat(questions()).isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldStoreNothingWhenTheWorkspaceIsPurgedMeanwhile() {
        beforeTheReview.set(() ->
                purgeIdle(fixtureSql.asCaller(lifecycle), scenario.workspace().getWorkspaceSlug()));

        // The session can hear a refusal or an error: its store goes with the workspace.
        var _ = catchThrowable(() -> ask("call-1"));

        assertThat(owner.queryForList("SELECT address FROM session WHERE workspace_id=?", workspace))
                .as("the purge is done")
                .isEmpty();
        assertThat(questions()).isEmpty();
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepAQuestionDuringNewsAndAnotherQuestion() {
        beforeTheReview.set(() -> {
            wake();
            ask("call-2");
        });

        assertThat(ask("call-1").has("review")).isTrue();
        assertThat(questions()).containsExactly("Is the retry safe?");
    }

    private static void nothing() {}

    private void wake() {
        SessionWakes target = AopTestUtils.getTargetObject(wakes);
        fixtureSql.first().bind().run(() -> target.wake(new SessionWoken(workspace, "shared:" + item)));
    }

    /** The listeners run at once: only the order against the question counts here. */
    private void erase(Erasure erasure) {
        fixtureSql.first().bind().run(() -> tell(erasure));
    }

    private void tell(Erasure erasure) {
        ToolDisconnects listeners = AopTestUtils.getTargetObject(disconnects);
        var since = Instant.now().minus(Duration.ofDays(1));
        switch (erasure) {
            case PERSON ->
                listeners.forget(
                        new PersonWorkErased(UUID.randomUUID(), workspace, since, Set.of(Long.toString(item))));
            case DELETED_SOURCE ->
                listeners.forget(new ItemsErased(UUID.randomUUID(), workspace, Set.of(item + 1), since, null));
            case SOURCE_OF_A_LOOK ->
                listeners.forget(new ForgetLooks(UUID.randomUUID(), workspace, since, null, null, Map.of()));
        }
    }

    /** As the controller of the runtime does, in the organization and the workspace of the session. */
    private JsonNode ask(String call) {
        return fixtureSql
                .first()
                .bind()
                .call(() -> OrganizationJobs.workspace(workspace)
                        .call(() -> works.invoke(
                                new Binding(workspace, "session:shared:" + item, 0, 1, "OPERATIONAL"),
                                "review",
                                json.readTree("""
                                {"key":"%s","item":"%d","question":"Is the retry safe?","cause":{"source":"event","id":"event-1"}}
                                """.formatted(call, item)))));
    }

    private List<String> questions() {
        return Objects.requireNonNull(owner.queryForList(
                "SELECT COALESCE(question,'') FROM review WHERE workspace_id=?", String.class, workspace));
    }
}
