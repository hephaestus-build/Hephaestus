package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

@DisplayName("GitLab Milestone Processor")
class GitLabMilestoneProcessorIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    @Autowired
    private WorkspaceRepository workspaces;

    private Workspace workspace = new Workspace();

    @Override
    public long serviceWorkspaceId() {
        return workspace.getId();
    }

    private static final String FIXTURE_ORG_LOGIN = "hephaestustest";
    private static final String FIXTURE_REPO_FULL_NAME = "hephaestustest/demo-repository";

    @Autowired
    private GitLabMilestoneProcessor milestoneProcessor;

    @Autowired
    private GitLabMilestoneRepository milestoneRepository;

    @Autowired
    private ProjectRepository repositoryRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private Project testRepository;
    private IdentityProvider gitlabProvider;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        setupTestData();
    }

    @Nested
    class ProcessMethod {

        @Test
        void shouldCreateNewMilestone() {
            GitLabMilestoneDTO dto = new GitLabMilestoneDTO(
                    18066L,
                    2,
                    "v2.0.0",
                    "Second major release",
                    "active",
                    "2026-06-01",
                    "/hephaestustest/demo-repository/-/milestones/2",
                    null,
                    false,
                    "2026-01-31T18:27:14Z",
                    "2026-01-31T18:27:14Z");

            GitLabMilestone result =
                    milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());

            assertThat(result).isNotNull();
            assertThat(result.getNativeId()).isEqualTo(18066L);
            assertThat(result.getIid()).isEqualTo(2);
            assertThat(result.getTitle()).isEqualTo("v2.0.0");
            assertThat(result.getDescription()).isEqualTo("Second major release");
            assertThat(result.getState()).isEqualTo(GitLabMilestone.State.ACTIVE);
            assertThat(result.getDueOn())
                    .isEqualTo(LocalDate.of(2026, 6, 1)
                            .atStartOfDay(ZoneOffset.UTC)
                            .toInstant());
            assertThat(result.getWebUrl())
                    .isEqualTo("https://gitlab.lrz.de/hephaestustest/demo-repository/-/milestones/2");
            assertThat(result.getCreatedAt()).isNotNull();
            assertThat(result.getUpdatedAt()).isNotNull();
            assertThat(result.getLastSyncAt()).isNotNull();
        }

        @Test
        void shouldKeepTheActiveState() {
            GitLabMilestoneDTO dto = createDto(1, "active");

            GitLabMilestone result =
                    milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());

            assertThat(result).isNotNull();
            assertThat(result.getState()).isEqualTo(GitLabMilestone.State.ACTIVE);
        }

        @Test
        void shouldMapClosedStateToClosed() {
            GitLabMilestoneDTO dto = new GitLabMilestoneDTO(
                    18066L,
                    2,
                    "v2.0.0",
                    null,
                    "closed",
                    null,
                    null,
                    null,
                    false,
                    "2026-01-31T18:27:14Z",
                    "2026-01-31T18:27:16Z");

            GitLabMilestone result =
                    milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());

            assertThat(result).isNotNull();
            assertThat(result.getState()).isEqualTo(GitLabMilestone.State.CLOSED);
        }

        @Test
        @DisplayName("clears closedAt when milestone is reopened")
        void shouldRestoreTheActiveStateOnReopen() {
            // Create as closed
            GitLabMilestoneDTO closedDto = new GitLabMilestoneDTO(
                    18066L,
                    2,
                    "v2.0.0",
                    null,
                    "closed",
                    null,
                    null,
                    null,
                    false,
                    "2026-01-31T18:27:14Z",
                    "2026-01-31T18:27:16Z");
            milestoneProcessor.process(closedDto, testRepository.getServerId(), testRepository, Instant.now());

            // Reopen
            GitLabMilestoneDTO reopenDto = new GitLabMilestoneDTO(
                    18066L,
                    2,
                    "v2.0.0",
                    null,
                    "active",
                    null,
                    null,
                    null,
                    false,
                    "2026-01-31T18:27:14Z",
                    "2026-01-31T18:27:19Z");
            GitLabMilestone result =
                    milestoneProcessor.process(reopenDto, testRepository.getServerId(), testRepository, Instant.now());

            assertThat(result).isNotNull();
            assertThat(result.getState()).isEqualTo(GitLabMilestone.State.ACTIVE);
        }

        @Test
        void shouldUpdateExistingMilestone() {
            // Create
            GitLabMilestoneDTO createDto = createDto(2, "active");
            milestoneProcessor.process(createDto, testRepository.getServerId(), testRepository, Instant.now());

            // Update
            GitLabMilestoneDTO updateDto = new GitLabMilestoneDTO(
                    18066L,
                    2,
                    "v2.0.0 - Updated",
                    "Updated description",
                    "active",
                    "2026-12-31",
                    null,
                    null,
                    false,
                    "2026-01-31T18:27:14Z",
                    "2026-02-15T10:00:00Z");
            GitLabMilestone result =
                    milestoneProcessor.process(updateDto, testRepository.getServerId(), testRepository, Instant.now());

            assertThat(result).isNotNull();
            assertThat(result.getTitle()).isEqualTo("v2.0.0 - Updated");
            assertThat(result.getDescription()).isEqualTo("Updated description");
            assertThat(result.getDueOn())
                    .isEqualTo(LocalDate.of(2026, 12, 31)
                            .atStartOfDay(ZoneOffset.UTC)
                            .toInstant());

            assertThat(storedIds()).containsExactly(18066L);
        }

        @Test
        @DisplayName("is idempotent — processing same DTO twice produces one milestone")
        void shouldBeIdempotent() {
            GitLabMilestoneDTO dto = createDto(2, "active");

            milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());
            milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());

            assertThat(storedIds()).containsExactly(18066L);
        }

        @Test
        void shouldKeepTheGroupMilestonesNativeIdAndNumber() {
            GitLabMilestoneDTO dto = new GitLabMilestoneDTO(
                    99999L, 5, "Group Milestone", "Inherited", "active", null, null, null, true, null, null);

            GitLabMilestone result =
                    milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());

            assertThat(result).isNotNull();
            assertThat(result.getNativeId()).isEqualTo(99999L);
            assertThat(result.getIid()).isEqualTo(5);
        }

        @Test
        void shouldConstructHtmlUrlFromWebPath() {
            GitLabMilestoneDTO dto = new GitLabMilestoneDTO(
                    18066L,
                    2,
                    "v2.0.0",
                    null,
                    "active",
                    null,
                    "/hephaestustest/demo-repository/-/milestones/2",
                    null,
                    false,
                    null,
                    null);

            GitLabMilestone result =
                    milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());

            assertThat(result).isNotNull();
            assertThat(result.getWebUrl())
                    .isEqualTo("https://gitlab.lrz.de/hephaestustest/demo-repository/-/milestones/2");
        }

        @Test
        void shouldConstructHtmlUrlFromProjectWebUrl() {
            GitLabMilestoneDTO dto = new GitLabMilestoneDTO(
                    18066L,
                    2,
                    "v2.0.0",
                    null,
                    "active",
                    null,
                    null,
                    "https://gitlab.lrz.de/hephaestustest/demo-repository",
                    false,
                    null,
                    null);

            GitLabMilestone result =
                    milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());

            assertThat(result).isNotNull();
            assertThat(result.getWebUrl())
                    .isEqualTo("https://gitlab.lrz.de/hephaestustest/demo-repository/-/milestones/2");
        }

        @Test
        void shouldParseDueDate() {
            GitLabMilestoneDTO dto = new GitLabMilestoneDTO(
                    18066L, 2, "v2.0.0", null, "active", "2026-06-01", null, null, false, null, null);

            GitLabMilestone result =
                    milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());

            assertThat(result).isNotNull();
            assertThat(result.getDueOn())
                    .isEqualTo(LocalDate.of(2026, 6, 1)
                            .atStartOfDay(ZoneOffset.UTC)
                            .toInstant());
        }

        @Test
        void shouldHandleNullDescription() {
            GitLabMilestoneDTO dto = createDto(2, "active");

            GitLabMilestone result =
                    milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());

            assertThat(result).isNotNull();
            assertThat(result.getDescription()).isNull();
        }

        @Test
        void shouldHandleNullDueDate() {
            GitLabMilestoneDTO dto =
                    new GitLabMilestoneDTO(18066L, 2, "v2.0.0", null, "active", null, null, null, false, null, null);

            GitLabMilestone result =
                    milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());

            assertThat(result).isNotNull();
            assertThat(result.getDueOn()).isNull();
        }

        @Test
        void shouldReturnNullForNullDto() {
            GitLabMilestone result = milestoneProcessor.findOrCreate(null, testRepository);

            assertThat(result).isNull();
        }

        @Test
        void shouldReturnNullForInvalidIid() {
            GitLabMilestoneDTO dto =
                    new GitLabMilestoneDTO(18066L, 0, "Invalid", null, "active", null, null, null, false, null, null);

            GitLabMilestone result =
                    milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());

            assertThat(result).isNull();
        }

        @Test
        void shouldDefaultToActiveForNullState() {
            GitLabMilestoneDTO dto =
                    new GitLabMilestoneDTO(18066L, 2, "v2.0.0", null, null, null, null, null, false, null, null);

            GitLabMilestone result =
                    milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());

            assertThat(result).isNotNull();
            assertThat(result.getState()).isEqualTo(GitLabMilestone.State.ACTIVE);
        }
    }

    @Nested
    class LateDelivery {

        private static final String EARLIER = "2026-02-01T10:00:00Z";
        private static final String LATER = "2026-02-02T10:00:00Z";

        private GitLabMilestoneDTO snapshot(String title, String state, String description, String updatedAt) {
            return new GitLabMilestoneDTO(
                    18070L, 9, title, description, state, null, null, null, false, EARLIER, updatedAt);
        }

        private GitLabMilestone stored() {
            return milestoneRepository
                    .findByProject_IdAndIid(testRepository.getId(), 9)
                    .orElseThrow();
        }

        @Test
        void shouldKeepTheNewerMilestoneWhenAnOlderHookArrivesLate() {
            milestoneProcessor.process(
                    snapshot("Release", "closed", "text 4", LATER), testRepository.getServerId(), testRepository, null);

            milestoneProcessor.process(
                    snapshot("Draft", "active", "text 1", EARLIER), testRepository.getServerId(), testRepository, null);

            assertThat(stored().getTitle()).isEqualTo("Release");
            assertThat(stored().getState()).isEqualTo(GitLabMilestone.State.CLOSED);
        }

        @Test
        void shouldKeepTheStoredMilestoneWhenAHookCarriesTheSameVersion() {
            milestoneProcessor.process(
                    snapshot("Release", "closed", "text 4", LATER), testRepository.getServerId(), testRepository, null);

            milestoneProcessor.process(
                    snapshot("Draft", "active", "text 1", LATER), testRepository.getServerId(), testRepository, null);

            assertThat(stored().getTitle()).isEqualTo("Release");
            assertThat(stored().getState()).isEqualTo(GitLabMilestone.State.CLOSED);
        }

        @Test
        void shouldRefreshTheDescriptionWhenASyncReadBegunAfterTheLastWriteCarriesTheSameVersion() {
            milestoneProcessor.process(
                    snapshot("Release", "active", "text 1", LATER), testRepository.getServerId(), testRepository, null);
            Instant readAfterTheWrite = Instant.now().plusSeconds(1);

            milestoneProcessor.process(
                    snapshot("Release", "active", "text 3", LATER),
                    testRepository.getServerId(),
                    testRepository,
                    readAfterTheWrite);

            assertThat(stored().getDescription()).isEqualTo("text 3");
        }

        @Test
        void shouldKeepTheStoredDescriptionWhenASyncReadBegunBeforeTheLastWriteCarriesTheSameVersion() {
            Instant readBeforeTheWrite = Instant.now().minusSeconds(60);
            milestoneProcessor.process(
                    snapshot("Release", "active", "text 1", LATER), testRepository.getServerId(), testRepository, null);

            milestoneProcessor.process(
                    snapshot("Release", "active", "text 3", LATER),
                    testRepository.getServerId(),
                    testRepository,
                    readBeforeTheWrite);

            assertThat(stored().getDescription()).isEqualTo("text 1");
        }
    }

    @Nested
    class GroupMilestones {

        @Test
        void shouldShareTheGroupMilestoneAcrossProjects() {
            Project secondRepo = createRepository(246766L, "other-repository", FIXTURE_ORG_LOGIN + "/other-repository");

            GitLabMilestoneDTO groupDto = new GitLabMilestoneDTO(
                    42_000L,
                    7,
                    "Sprint 7",
                    "Group-wide sprint",
                    "active",
                    "2026-06-30",
                    "/hephaestustest/-/milestones/7",
                    null,
                    true,
                    "2026-01-10T10:00:00Z",
                    "2026-01-10T10:00:00Z");

            GitLabMilestone first =
                    milestoneProcessor.process(groupDto, testRepository.getServerId(), testRepository, Instant.now());
            GitLabMilestone second =
                    milestoneProcessor.process(groupDto, secondRepo.getServerId(), secondRepo, Instant.now());

            assertThat(first).isNotNull();
            assertThat(second).isNotNull();
            assertThat(first.getId()).isEqualTo(second.getId());
            assertThat(second.getProject()).isNull();
        }

        @Test
        void shouldPersistGroupDescriptionAndDueDate() {
            GitLabMilestoneDTO groupDto = new GitLabMilestoneDTO(
                    42_002L,
                    9,
                    "Sprint 9",
                    "End-of-quarter milestone",
                    "closed",
                    "2026-03-31",
                    "/hephaestustest/-/milestones/9",
                    null,
                    true,
                    "2026-03-01T10:00:00Z",
                    "2026-03-30T23:59:59Z");

            GitLabMilestone result =
                    milestoneProcessor.process(groupDto, testRepository.getServerId(), testRepository, Instant.now());

            assertThat(result).isNotNull();
            assertThat(result.getDescription()).isEqualTo("End-of-quarter milestone");
            assertThat(result.getDueOn())
                    .isEqualTo(LocalDate.of(2026, 3, 31)
                            .atStartOfDay(ZoneOffset.UTC)
                            .toInstant());
            assertThat(result.getState()).isEqualTo(GitLabMilestone.State.CLOSED);
        }

        /** A project, its group and the group above it each count their milestones from 1. */
        @Test
        void shouldKeepTheMilestonesOfTheProjectAndOfEachGroupApartWhenTheyShareANumber() {
            GitLabMilestoneDTO own =
                    milestone(501L, "Project M1", "/hephaestustest/demo-repository/-/milestones/1", false);
            GitLabMilestoneDTO group = milestone(502L, "Group M1", "/groups/hephaestustest/-/milestones/1", true);
            GitLabMilestoneDTO parent = milestone(503L, "Parent M1", "/groups/parent/-/milestones/1", true);

            for (int pass = 0; pass < 2; pass++) {
                for (GitLabMilestoneDTO dto : List.of(group, own, parent)) {
                    milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());
                }
            }

            assertThat(storedIds()).containsExactlyInAnyOrder(501L, 502L, 503L);
            assertThat(titleOf(501L)).isEqualTo("Project M1");
            assertThat(titleOf(502L)).isEqualTo("Group M1");
            assertThat(titleOf(503L)).isEqualTo("Parent M1");
        }

        /** Earlier versions stored the project's and the group's milestone in one row, under the number they share. */
        @ParameterizedTest
        @CsvSource({"true,501", "false,501", "true,-1", "false,-1"})
        void shouldGiveARowOfAnEarlierVersionToTheMilestoneThatItShows(boolean groupFirst, long storedId) {
            GitLabMilestoneDTO own =
                    milestone(501L, "Project M1", "/hephaestustest/demo-repository/-/milestones/1", false);
            GitLabMilestoneDTO group = milestone(502L, "Group M1", "/groups/hephaestustest/-/milestones/1", true);
            GitLabMilestone merged = Objects.requireNonNull(
                    milestoneProcessor.process(group, testRepository.getServerId(), testRepository, Instant.now()));
            merged.setProject(testRepository);
            merged.setIid(storedId < 0 ? null : 1);
            merged.setNativeId(storedId < 0 ? null : storedId);
            merged.setDescription("About the group's milestone");
            merged.setUpdatedAt(Instant.parse("2026-09-01T00:00:00Z"));
            milestoneRepository.saveAndFlush(merged);

            for (GitLabMilestoneDTO dto : groupFirst ? List.of(group, own) : List.of(own, group)) {
                milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());
            }

            assertThat(titleOf(501L)).isEqualTo("Project M1");
            assertThat(titleOf(502L)).isEqualTo("Group M1");
            assertThat(stored(501L).getDescription()).isNull();
            assertThat(storedIds()).containsExactlyInAnyOrder(501L, 502L);
        }

        /** Earlier versions also stored the milestones of the group's other projects in every project. */
        @ParameterizedTest
        @ValueSource(longs = {501, -1})
        void shouldGiveARowThatShowsAnotherProjectsMilestoneBackToTheProject(long storedId) {
            GitLabMilestoneDTO other = milestone(504L, "Other M1", "/hephaestustest/other/-/milestones/1", false);
            GitLabMilestone mixed = Objects.requireNonNull(
                    milestoneProcessor.process(other, testRepository.getServerId(), testRepository, Instant.now()));
            mixed.setNativeId(storedId < 0 ? null : storedId);
            mixed.setDescription("About the other project's milestone");
            mixed.setUpdatedAt(Instant.parse("2026-09-01T00:00:00Z"));
            milestoneRepository.saveAndFlush(mixed);

            milestoneProcessor.process(
                    milestone(501L, "Project M1", "/hephaestustest/demo-repository/-/milestones/1", false),
                    testRepository.getServerId(),
                    testRepository,
                    Instant.now());

            assertThat(storedIds()).containsExactly(501L);
            assertThat(titleOf(501L)).isEqualTo("Project M1");
            assertThat(stored(501L).getDescription()).isNull();
        }

        private String titleOf(long gitLabId) {
            return Objects.requireNonNull(stored(gitLabId).getTitle());
        }

        private GitLabMilestone stored(long gitLabId) {
            return milestoneRepository
                    .findByServerIdAndNativeId(testRepository.getServerId(), gitLabId)
                    .orElseThrow();
        }

        private GitLabMilestoneDTO milestone(long id, String title, String webPath, boolean groupMilestone) {
            return new GitLabMilestoneDTO(
                    id,
                    1,
                    title,
                    null,
                    "active",
                    null,
                    webPath,
                    null,
                    groupMilestone,
                    "2026-01-10T10:00:00Z",
                    "2026-01-10T10:00:00Z");
        }

        private Project createRepository(long nativeId, String name, String fullName) {
            Project repo = new Project();
            repo.setNativeId(nativeId);
            repo.setName(name);
            repo.setPathWithNamespace(fullName);
            repo.setWebUrl("https://gitlab.lrz.de/" + fullName);
            repo.setDefaultBranch("main");
            repo.setCreatedAt(testRepository.getCreatedAt());
            repo.setUpdatedAt(testRepository.getUpdatedAt());
            repo.setServerId(Objects.requireNonNull(gitlabProvider.getId()));
            return repositoryRepository.save(repo);
        }
    }

    @Nested
    class DeleteMethod {

        @Test
        @DisplayName("deletes milestone")
        void shouldDeleteMilestone() {
            GitLabMilestoneDTO dto = createDto(2, "active");
            GitLabMilestone milestone =
                    milestoneProcessor.process(dto, testRepository.getServerId(), testRepository, Instant.now());

            assertNotNull(milestone);
            assertThat(milestoneProcessor.removeUnlisted(testRepository.getId(), List.of()))
                    .isOne();

            assertThat(milestoneRepository.findById(milestone.getId())).isEmpty();
        }
    }

    /** An issue or a merge request can name a milestone that no listing stored yet. */
    @Nested
    class FindOrCreateMethod {

        @Test
        void shouldStoreTheMilestoneOfAnItemOnceAndLetTheNextListingCompleteIt() {
            GitLabMilestone stored =
                    Objects.requireNonNull(milestoneProcessor.findOrCreate(ofItem("closed", false), testRepository));
            GitLabMilestone again =
                    Objects.requireNonNull(milestoneProcessor.findOrCreate(ofItem("closed", false), testRepository));

            assertThat(again.getId()).isEqualTo(stored.getId());
            assertThat(stored.getNativeId()).isEqualTo(18066L);
            assertThat(stored.getTitle()).isEqualTo("v2.0.0");
            assertThat(stored.getState()).isEqualTo(GitLabMilestone.State.CLOSED);
            assertThat(stored.getWebUrl()).endsWith("/hephaestustest/demo-repository/-/milestones/4");

            milestoneProcessor.process(
                    new GitLabMilestoneDTO(
                            18066L,
                            4,
                            "v2.0.0",
                            "The second version",
                            "closed",
                            "2026-06-01",
                            "/hephaestustest/demo-repository/-/milestones/4",
                            null,
                            false,
                            "2026-01-01T00:00:00Z",
                            "2026-02-01T00:00:00Z"),
                    testRepository.getServerId(),
                    testRepository,
                    Instant.now());

            GitLabMilestone listed = milestoneRepository
                    .findByProject_IdAndIid(testRepository.getId(), 4)
                    .orElseThrow();
            assertThat(listed.getId()).isEqualTo(stored.getId());
            assertThat(listed.getDescription()).isEqualTo("The second version");
            assertThat(listed.getUpdatedAt()).isEqualTo(Instant.parse("2026-02-01T00:00:00Z"));
        }

        @Test
        void shouldGiveAGroupMilestoneOfAnItemTheIdThatTheListingGivesIt() {
            GitLabMilestone stored =
                    Objects.requireNonNull(milestoneProcessor.findOrCreate(ofItem("active", true), testRepository));

            milestoneProcessor.process(
                    ofItem("active", true), testRepository.getServerId(), testRepository, Instant.now());

            assertThat(storedIds()).containsExactly(18066L);
            assertThat(milestoneRepository.findByServerIdAndNativeId(testRepository.getServerId(), 18066L))
                    .hasValueSatisfying(listed -> {
                        assertThat(listed.getId()).isEqualTo(stored.getId());
                        assertThat(listed.getIid()).isEqualTo(4);
                    });
        }

        private GitLabMilestoneDTO ofItem(String state, boolean groupMilestone) {
            return new GitLabMilestoneDTO(
                    18066L,
                    4,
                    "v2.0.0",
                    null,
                    state,
                    null,
                    "/hephaestustest/demo-repository/-/milestones/4",
                    null,
                    groupMilestone,
                    null,
                    null);
        }
    }

    // Helpers

    private GitLabMilestoneDTO createDto(int iid, String state) {
        return new GitLabMilestoneDTO(18066L, iid, "v2.0.0", null, state, null, null, null, false, null, null);
    }

    // Test Data Setup

    private void setupTestData() {
        workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("milestones"));
        gitlabProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")));

        testRepository = new Project();
        testRepository.setNativeId(246765L);
        testRepository.setName("demo-repository");
        testRepository.setPathWithNamespace(FIXTURE_REPO_FULL_NAME);
        testRepository.setWebUrl("https://gitlab.lrz.de/hephaestustest/demo-repository");
        testRepository.setDefaultBranch("main");
        testRepository.setCreatedAt(Instant.now());
        testRepository.setUpdatedAt(Instant.now());
        testRepository.setServerId(Objects.requireNonNull(gitlabProvider.getId()));
        testRepository = repositoryRepository.save(testRepository);
    }

    /** GitLab's ids of the milestones of this server. */
    private List<Long> storedIds() {
        return jdbc.query(
                "SELECT native_id FROM gitlab.milestone WHERE server_id = ?",
                (row, number) -> row.getLong(1),
                testRepository.getServerId());
    }
}
