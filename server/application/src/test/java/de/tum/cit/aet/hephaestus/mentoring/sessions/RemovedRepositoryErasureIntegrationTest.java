package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static de.tum.cit.aet.hephaestus.testconfig.SessionStores.REPEATED;
import static de.tum.cit.aet.hephaestus.testconfig.SessionStores.UNRELATED;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring.GitLabStoppedProjectService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredRepositoryRemovals;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SessionStores;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Work;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** An admin who removes a repository erases what Hephaestus made from its work, in that workspace alone. */
class RemovedRepositoryErasureIntegrationTest extends BaseIntegrationTest {
    private static final String OF_OTHER_WORK = "Your change in another repository has a clear title.";

    private enum Tool {
        GITHUB(IdentityProviderType.GITHUB, ItemKind.GITHUB_PULL_REQUEST, "https://github.com"),
        GITLAB(IdentityProviderType.GITLAB, ItemKind.GITLAB_MERGE_REQUEST, "https://gitlab.example.test");

        private final IdentityProviderType type;
        private final String change;
        private final String server;

        Tool(IdentityProviderType type, String change, String server) {
            this.type = type;
            this.change = change;
            this.server = server;
        }
    }

    private enum By {
        ADMIN,
        RESTORE
    }

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private RuntimeClient runtime;

    @Autowired
    private WorkspaceRepositoryMonitorService monitoring;

    @Autowired
    private GitLabStoppedProjectService stopped;

    @Autowired
    private RestoredRepositoryRemovals recovery;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate rows;

    @Autowired
    private ObjectMapper json;

    private SessionStores stores;

    /** What one workspace has of the repository: a Check about its change and two answers. */
    private record Derived(
            String slug, long workspace, long connection, long monitor, long root, long person, UUID check) {}

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        stores = new SessionStores(runtime, json);
        monitoring = fixtureSql.asWorkspaceCaller(monitoring);
        stopped = fixtureSql.asWorkspaceCaller(stopped);
        recovery = fixtureSql.asWorkspaceCaller(recovery);
    }

    @ParameterizedTest
    @CsvSource({"GITHUB, ADMIN", "GITHUB, RESTORE", "GITLAB, ADMIN", "GITLAB, RESTORE"})
    void shouldEraseWhatRestsOnARemovedRepositoryOnlyInTheWorkspaceThatRemovesIt(Tool tool, By by) {
        Scenario first = data.scenario(new ItemKind(tool.change));
        Scenario second = data.inAnotherWorkspace(first);
        Work change = changeOf(tool);
        Derived removing = derive(first, change);
        Derived keeping = derive(second, change);

        switch (by) {
            case ADMIN -> removeByAdmin(tool, removing, change.place());
            case RESTORE ->
                removeAgain(tool, removing, change.place(), Instant.now().plus(Duration.ofMinutes(5)));
        }

        assertThat(exists(removing.check())).isFalse();
        assertThat(stores.of(removing.workspace(), removing.person())).containsExactly(UNRELATED, OF_OTHER_WORK);
        assertKept(keeping);
        if (by == By.ADMIN)
            assertThat(copiesErasedThrough(removing))
                    .as("a restore repeats the removal up to this time")
                    .isNotNull();
    }

    /** Null if the tool withdrew the repository. */
    @ParameterizedTest
    @EnumSource(Tool.class)
    void shouldKeepWhatRestsOnTheRepositoryWhenTheRecordedRemovalKeptIt(Tool tool) {
        Scenario scenario = data.scenario(new ItemKind(tool.change));
        Work change = changeOf(tool);
        Derived removing = derive(scenario, change);

        removeAgain(tool, removing, change.place(), null);

        assertKept(removing);
    }

    /** No admin decided it here, and the tool can give the repository again. */
    @ParameterizedTest
    @EnumSource(Tool.class)
    void shouldKeepWhatRestsOnARepositoryThatTheToolTakesAway(Tool tool) {
        Scenario scenario = data.scenario(new ItemKind(tool.change));
        Work change = changeOf(tool);
        Derived losing = derive(scenario, change);

        monitoring.removeDeletedRepository(
                losing.workspace(),
                losing.connection(),
                change.place().serverId(),
                change.place().nativeId());

        assertKept(losing);
        assertThat(copiesErasedThrough(losing))
                .as("a restore erases nothing for the recorded loss")
                .isNull();
    }

    @Test
    void shouldKeepWhatRestsOnAProjectThatAnAdminPauses() {
        Scenario scenario = data.scenario(new ItemKind(ItemKind.GITLAB_MERGE_REQUEST));
        Work change = changeOf(Tool.GITLAB);
        Derived pausing = derive(scenario, change);

        takeOffTheList(pausing, change.place());

        assertKept(pausing);
    }

    /** Another group of the same server still reads the project for this workspace. */
    @Test
    void shouldKeepWhatRestsOnWorkThatAnotherConnectionOfTheWorkspaceReads() {
        Scenario scenario = data.scenario(new ItemKind(ItemKind.GITLAB_MERGE_REQUEST));
        Work change = changeOf(Tool.GITLAB);
        Derived removing = derive(scenario, change);
        long other = Objects.requireNonNull(
                rows.queryForObject("""
                INSERT INTO connection(workspace_id,kind,credentials_associated_data,state,config,server_url,origin,
                    gitlab_group_id)
                SELECT workspace_id,kind,gen_random_uuid()::text,'ACTIVE',config,server_url,origin,gitlab_group_id + 1
                FROM connection WHERE workspace_id=? AND id=? RETURNING id
                """, Long.class, removing.workspace(), removing.connection()));
        StoredWorkFixtures.connect(rows, removing.workspace(), other, change.place());
        change.select(removing.workspace(), other);

        removeByAdmin(Tool.GITLAB, removing, change.place());

        assertKept(removing);
    }

    private Work changeOf(Tool tool) {
        var provider = providers.findByTypeAndServerUrl(tool.type, tool.server).orElseThrow();
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var place = StoredWorkFixtures.place(rows, provider, "team/removed-" + nativeId, nativeId, "PRIVATE");
        return StoredWorkFixtures.work(rows, place, true, 1, "Retry the upload", "It retries without a limit.");
    }

    private Derived derive(Scenario scenario, Work change) {
        long workspace = scenario.workspace().getId();
        long connection = WorkspaceTestFixtures.sourceId(workspace);
        long person = Objects.requireNonNull(scenario.account().getId());
        long monitor = StoredWorkFixtures.connect(rows, workspace, connection, change.place());
        long root = change.place().select(workspace, connection).itemId();
        long item = change.select(workspace, connection).itemId();
        UUID check = data.check(data.onItem(scenario, item), CheckOutcome.NOT_MET, Instant.now())
                .getId();
        stores.saidNothingOfASource(workspace, person);
        stores.alsoSaidOf(workspace, person, REPEATED, Long.toString(item));
        stores.alsoSaidOf(
                workspace,
                person,
                OF_OTHER_WORK,
                Long.toString(Objects.requireNonNull(scenario.item().getId())));
        return new Derived(
                scenario.workspace().getWorkspaceSlug(), workspace, connection, monitor, root, person, check);
    }

    /** GitLab has a pause first, and then a removal of the work that the workspace kept. */
    private void removeByAdmin(Tool tool, Derived from, Place place) {
        takeOffTheList(from, place);
        if (tool == Tool.GITHUB) return;
        var receipt = stopped.getStoppedProjects(from.workspace(), from.connection())
                .getFirst()
                .receipt();
        stopped.removeStoppedProject(from.workspace(), from.connection(), place.nativeId(), receipt);
    }

    private void takeOffTheList(Derived from, Place place) {
        monitoring.removeRepositoryFromMonitor(from.slug(), from.connection(), place.path());
    }

    private void removeAgain(Tool tool, Derived from, Place place, @Nullable Instant copiesErasedThrough) {
        switch (tool) {
            case GITHUB -> recovery.removeMonitorAgain(from.workspace(), from.monitor(), copiesErasedThrough);
            case GITLAB ->
                assertThat(recovery.removeStoppedProjectAgain(
                                from.workspace(),
                                place.id(),
                                from.root(),
                                place.nativeId(),
                                from.connection(),
                                copiesErasedThrough))
                        .isTrue();
        }
    }

    private void assertKept(Derived kept) {
        assertThat(exists(kept.check())).isTrue();
        assertThat(stores.of(kept.workspace(), kept.person())).containsExactly(UNRELATED, REPEATED, OF_OTHER_WORK);
    }

    private boolean exists(UUID check) {
        return Boolean.TRUE.equals(
                rows.queryForObject("SELECT EXISTS (SELECT FROM review_check WHERE id = ?)", Boolean.class, check));
    }

    private @Nullable String copiesErasedThrough(Derived removed) {
        return rows.queryForObject("""
                SELECT refs->>'copiesErasedThrough' FROM privacy_journal
                WHERE kind = 'REPOSITORY_REMOVED' AND refs->>'workspaceId' = ?
                """, String.class, Long.toString(removed.workspace()));
    }
}
