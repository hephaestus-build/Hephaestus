package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionWoken;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SharedTestDoubles;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.Parameter;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A purge does not wait for the turns of the sessions. A session can have a turn that runs, and a wake that is stored and
 * not delivered. After the purge neither sends anything, and neither brings a row or a store back.
 */
@ParameterizedClass
@ValueSource(booleans = {false, true})
class SessionsOfAPurgedWorkspaceIntegrationTest extends AbstractWorkspaceIntegrationTest {
    /** Each table that a session, its plan, a review or a send writes. */
    private static final List<String> WRITTEN = List.of(
            "session", "item_news_head", "item_news", "feedback_delivery", "session_person", "agent_action", "review");

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private ReviewService reviews;

    @Autowired
    private ItemPlans plans;

    @Autowired
    private SessionWakes wakes;

    @Autowired
    private PersonalCallbacks mentors;

    @Autowired
    private WorkCallbacks works;

    @Autowired
    private RuntimeClient runtime;

    @Autowired
    private ObjectMapper json;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private ReviewIntegrationData.Scenario scenario;
    private long workspace;
    private long item;
    private long person;
    private String personal;
    private String work;

    @Parameter
    boolean gitLab;

    @BeforeEach
    void startTheSessions() {
        data = fixtureSql.asCaller(data);
        lifecycle = fixtureSql.asCaller(lifecycle);
        scenario = gitLab ? monitored.ofGitLab(data.scenario()) : monitored.of(data.scenario());
        workspace = scenario.workspace().getId();
        item = scenario.item().getId();
        person = Objects.requireNonNull(scenario.account().getId());
        personal = Sessions.personal(workspace, person);
        work = Sessions.shared(item);
        owner.update(
                "INSERT INTO session(address,workspace_id,account_id) VALUES (?,?,?),(?,?,NULL)",
                personal,
                workspace,
                person,
                work,
                workspace);
        plans.push(workspace, item, "push-1", "B");
        doReturn(SharedTestDoubles.runtimeState("canceled"))
                .when(runtime)
                .post(eq("control"), eq(workspace), startsWith("session:"), eq("system"), eq("erase"), any());
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @EnumSource(names = {"QUEUED", "RUNNING"})
    void shouldEraseTheSessionsAndLetNothingComeBackWhenTheWorkspaceIsPurgedDuringTheirWork(ReviewStatus review) {
        var ordered = Instant.now();
        var active = data.activeReview(scenario, person, review, ordered, person);

        purgeIdle(lifecycle, scenario.workspace().getWorkspaceSlug());

        for (String session : List.of(personal, work))
            verify(runtime, timeout(10_000).atLeastOnce())
                    .post(eq("control"), eq(workspace), eq("session:" + session), eq("system"), eq("erase"), any());
        assertNothingIsLeft();

        var lateCompletion = new ReviewCompletion(ReviewStatus.COMPLETE, null, Instant.now(), ordered);
        assertThatThrownBy(() -> called(() -> {
                    reviews.complete(workspace, active.getId(), lateCompletion);
                    return true;
                }))
                .isInstanceOf(NoSuchElementException.class);

        // The wakes that were stored before the purge arrive now.
        for (String session : List.of(personal, work)) {
            var late = new SessionWoken(workspace, session);
            wakes.wake(late);
            verify(runtime, never())
                    .post(
                            eq("event"),
                            anyLong(),
                            anyString(),
                            anyString(),
                            eq(late.id().toString()),
                            any());
        }

        // A turn that runs until its engine hears of the erasure can still ask Java.
        for (var late : Map.of(
                        "together", request("say"),
                        "reply", json.createObjectNode(),
                        "profile", json.readTree("""
                                {"key":"late","change":{"op":"goal","goal":{"words":"Write tests","state":"active"}}}
                                """))
                .entrySet())
            assertThatThrownBy(() -> called(() -> mentors.invoke(asMentor(), late.getKey(), late.getValue())))
                    .as(late.getKey())
                    .isInstanceOf(SecurityException.class);
        assertThat(owner.queryForObject("SELECT count(*) FROM plan_goal WHERE account_id=?", Long.class, person))
                .isZero();
        assertThatThrownBy(() -> called(() -> works.invoke(asWork(), "together", request("say"))))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> called(() -> mentors.pay(asMentor(), "reserve", route -> {
                    throw new AssertionError("A model call of a purged workspace");
                })))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> called(() -> works.pay(asWork(), "reserve", route -> {
                    throw new AssertionError("A model call of a purged workspace");
                })))
                .isInstanceOf(SecurityException.class);
        assertNothingIsLeft();
    }

    /** Java takes the end of a turn without a check of access, so that a session whose person left can end too. */
    @UnboundEntryPoint
    @Test
    void shouldStartNoPlanAgainWhenATurnEndsAfterThePurge() {
        purgeIdle(lifecycle, scenario.workspace().getWorkspaceSlug());

        called(() -> works.invoke(asWork(), "ended", json.readTree("""
                {"turn":"01934765-da1a-7e6c-8539-cb093cabb4f3","end":"failed","unfinished":{"reason":"The turn could not finish.","items":[]}}
                """)));
        called(() -> mentors.invoke(asMentor(), "ended", json.readTree("""
                {"turn":"01934765-da1a-7e6c-8539-cb093cabb4f3","end":"failed","unfinished":{"reason":"The turn could not finish.","items":["%d"]}}
                """.formatted(item))));
        called(() -> mentors.invoke(asMentor(), "together", json.readTree("""
                {"op":"spoken","key":"late","request":
                    {"personal":"%s","item":"%d","token":"late","outcome":"said","text":"Told after the purge"}}
                """.formatted(personal, item))));

        assertNothingIsLeft();
    }

    /** As an entry point of production does, in the organization and the workspace of its call. */
    private <T> T called(Supplier<T> call) {
        return fixtureSql
                .first()
                .bind()
                .call(() -> OrganizationJobs.workspace(workspace).call(call::get));
    }

    private void assertNothingIsLeft() {
        assertThat(WRITTEN)
                .allSatisfy(table -> assertThat(owner.queryForObject(
                                "SELECT count(*) FROM " + table + " WHERE workspace_id=?", Long.class, workspace))
                        .as(table)
                        .isZero());
    }

    private JsonNode request(String op) {
        return json.createObjectNode().put("op", op).put("key", "late").set("request", json.createObjectNode());
    }

    private Binding asMentor() {
        return new Binding(workspace, "session:" + personal, person, 1, "PERSONAL");
    }

    private Binding asWork() {
        return new Binding(workspace, "session:" + work, 0, 1, "OPERATIONAL");
    }
}
