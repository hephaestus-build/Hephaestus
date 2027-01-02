package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** What a session reads about the practices of its workspace, through the row policies of the database. */
class PracticesOfASessionIntegrationTest extends AbstractWorkspaceIntegrationTest {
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
    private ObjectMapper json;

    @UnboundEntryPoint
    @Test
    void shouldReadThePracticesInUseOfItsOwnWorkspaceOnly() {
        var fixtures = fixtureSql.asCaller(data);
        var scenario = monitored.of(fixtures.scenario());
        long workspace = scenario.workspace().getId();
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

        var answers = List.of(
                called(
                        workspace,
                        () -> personal.invoke(
                                new Binding(workspace, "session:" + mine, person, 1, "PERSONAL"),
                                "practices",
                                json.createObjectNode())),
                called(
                        workspace,
                        () -> work.invoke(
                                new Binding(workspace, "session:" + shared, 0, 1, "OPERATIONAL"),
                                "practices",
                                json.createObjectNode())));

        assertThat(answers).allSatisfy(answer -> {
            assertThat(answer.path("workspace").asString())
                    .isEqualTo(scenario.workspace().getDisplayName());
            assertThat(answer.path("practices").valueStream()).contains(json.readTree("""
                    {"id":"errors-are-handled","title":"Errors are handled","summary":"Each error has an owner.",
                     "page":"Why."}
                    """));
            assertThat(answer.path("practices").findValuesAsString("id"))
                    .doesNotContain("error-handling", "errors-of-others");
        });
    }

    /** As the controller of the runtime does, in the organization and the workspace of the session. */
    private JsonNode called(long workspace, Supplier<JsonNode> call) {
        return fixtureSql
                .first()
                .bind()
                .call(() -> OrganizationJobs.workspace(workspace).call(call::get));
    }
}
