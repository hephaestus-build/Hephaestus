package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.mentoring.conversations.LearningAddress;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceAddress;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** What a session can offer a person to learn from, through the row policies of the database. */
class LearningOfASessionIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    private PublishedCriteria published;

    @Autowired
    private PersonalCallbacks personal;

    @Autowired
    private WorkCallbacks work;

    @Autowired
    private LearningAddress learning;

    @Autowired
    private WorkspaceAddress addresses;

    @Autowired
    private ObjectMapper json;

    @UnboundEntryPoint
    @Test
    void shouldOfferOnlyWhatItsOwnWorkspaceHasInUseWithItsAddress() {
        var fixtures = fixtureSql.asCaller(data);
        var seed = fixtures.scenario();
        long workspace = seed.workspace().getId();
        var scenario = called(workspace, () -> monitored.of(seed));
        long other = fixtures.scenario().workspace().getId();
        long person = Objects.requireNonNull(scenario.account().getId());
        var words = fixtureSql.asCaller(published);
        words.practice(workspace, "errors-are-handled", "Errors are handled", "Each error has an owner.");
        words.competency(workspace, "error-handling");
        words.practice(other, "errors-of-others", "Errors of others", "Another workspace wrote this.");
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("UPDATE account SET ai_choice='CLOUD', ai_choice_at=now() WHERE id=?", person);
        String mine = Sessions.personal(workspace, person);
        String shared = Sessions.shared(scenario.item().getId());
        owner.update(
                "INSERT INTO session(address,workspace_id,account_id) VALUES (?,?,?),(?,?,NULL)",
                mine,
                workspace,
                person,
                shared,
                workspace);

        owner.update("""
                INSERT INTO learning_link(workspace_id,from_id,from_type,to_id,to_type,position)
                SELECT p.workspace_id,p.id,p.type,c.id,c.type,0 FROM learning_entry p
                JOIN learning_entry c ON c.workspace_id=p.workspace_id AND c.key='error-handling'
                WHERE p.workspace_id=? AND p.key='errors-are-handled'
                """, workspace);
        String link = addresses.of(scenario.workspace().getWorkspaceSlug()) + "/learning/resources/errors-are-handled";

        assertThat(read(workspace, mine, person, shared, "")).allSatisfy(answer -> {
            assertThat(answer.path("workspace").asString())
                    .isEqualTo(scenario.workspace().getDisplayName());
            assertThat(answer.path("entries").valueStream()).contains(json.readTree("""
                            {"id":"errors-are-handled","type":"PRACTICE","title":"Errors are handled",
                             "summary":"Each error has an owner.","link":"%s"}
                            """.formatted(link)));
            assertThat(answer.path("entries").findValuesAsString("id"))
                    .contains("error-handling")
                    .doesNotContain("errors-of-others");
        });
        assertThat(read(workspace, mine, person, shared, "errors-are-handled"))
                .allSatisfy(answer -> assertThat(answer.path("entries"))
                        .singleElement()
                        .satisfies(entry -> {
                            assertThat(entry.path("page").asString()).isEqualTo("Why.");
                            assertThat(entry.path("helpsWith").valueStream().map(JsonNode::asString))
                                    .containsExactly("error-handling");
                        }));
        assertThat(read(workspace, mine, person, shared, "errors-of-others"))
                .allSatisfy(answer -> assertThat(answer.path("entries")).isEmpty());

        assertThat(called(workspace, () -> learning.among(workspace, Set.of(link, link + "-and-more"))))
                .as("an answer on the work keeps only an address that opens an entry")
                .containsExactly(link);
    }

    /** What the personal and the shared session read. */
    private List<JsonNode> read(long workspace, String mine, long person, String shared, String id) {
        var body = json.createObjectNode();
        if (!id.isEmpty()) body.put("id", id);
        return List.of(
                called(
                        workspace,
                        () -> personal.invoke(
                                new Binding(workspace, "session:" + mine, person, 1, "PERSONAL"), "learning", body)),
                called(
                        workspace,
                        () -> work.invoke(
                                new Binding(workspace, "session:" + shared, 0, 1, "OPERATIONAL"), "learning", body)));
    }

    /** As the controller of the runtime does, in the organization and the workspace of the session. */
    private <T> T called(long workspace, Supplier<T> call) {
        return fixtureSql
                .first()
                .bind()
                .call(() -> OrganizationJobs.workspace(workspace).call(call::get));
    }
}
