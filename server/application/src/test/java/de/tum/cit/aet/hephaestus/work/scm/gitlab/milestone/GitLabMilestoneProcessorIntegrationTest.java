package de.tum.cit.aet.hephaestus.work.scm.gitlab.milestone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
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

@DisplayName("GitLab Milestone Processor")
class GitLabMilestoneProcessorIntegrationTest extends BaseIntegrationTest {

    private static final String FIXTURE_ORG_LOGIN = "hephaestustest";
    private static final String FIXTURE_REPO_FULL_NAME = "hephaestustest/demo-repository";

    @Autowired
    private GitLabMilestoneProcessor milestoneProcessor;

    @Autowired
    private MilestoneRepository milestoneRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private SharedEventRecorder eventListener;

    private Repository testRepository;
    private Workspace testWorkspace;
    private IdentityProvider gitlabProvider;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        eventListener.clear();
        setupTestData();
    }

    private ProcessingContext testContext() {
        return ProcessingContext.forSync(testWorkspace.getId(), testRepository, IdentityProviderType.GITLAB);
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
                    3,
                    10,
                    "2026-01-31T18:27:14Z",
                    "2026-01-31T18:27:14Z");

            Milestone result = milestoneProcessor.process(dto, testRepository, testContext());

            assertThat(result).isNotNull();
            assertThat(result.getNativeId()).isEqualTo(18066L);
            assertThat(result.getNumber()).isEqualTo(2);
            assertThat(result.getTitle()).isEqualTo("v2.0.0");
            assertThat(result.getDescription()).isEqualTo("Second major release");
            assertThat(result.getState()).isEqualTo(Milestone.State.OPEN);
            assertThat(result.getDueOn())
                    .isEqualTo(LocalDate.of(2026, 6, 1)
                            .atStartOfDay(ZoneOffset.UTC)
                            .toInstant());
            assertThat(result.getHtmlUrl())
                    .isEqualTo("https://gitlab.lrz.de/hephaestustest/demo-repository/-/milestones/2");
            assertThat(result.getOpenIssuesCount()).isEqualTo(7);
            assertThat(result.getClosedIssuesCount()).isEqualTo(3);
            assertThat(result.getCreatedAt()).isNotNull();
            assertThat(result.getUpdatedAt()).isNotNull();
            assertThat(result.getLastSyncAt()).isNotNull();

            assertThat(eventListener.inRepository(ScmDomainEvent.MilestoneCreated.class, testRepository.getId()))
                    .hasSize(1);
        }

        @Test
        void shouldMapActiveStateToOpen() {
            GitLabMilestoneDTO dto = createDto(1, "active");

            Milestone result = milestoneProcessor.process(dto, testRepository, testContext());

            assertThat(result).isNotNull();
            assertThat(result.getState()).isEqualTo(Milestone.State.OPEN);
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
                    null,
                    null,
                    "2026-01-31T18:27:14Z",
                    "2026-01-31T18:27:16Z");

            Milestone result = milestoneProcessor.process(dto, testRepository, testContext());

            assertThat(result).isNotNull();
            assertThat(result.getState()).isEqualTo(Milestone.State.CLOSED);
            assertThat(result.getClosedAt()).isNotNull();
        }

        @Test
        @DisplayName("clears closedAt when milestone is reopened")
        void shouldClearClosedAtOnReopen() {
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
                    null,
                    null,
                    "2026-01-31T18:27:14Z",
                    "2026-01-31T18:27:16Z");
            milestoneProcessor.process(closedDto, testRepository, testContext());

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
                    null,
                    null,
                    "2026-01-31T18:27:14Z",
                    "2026-01-31T18:27:19Z");
            Milestone result = milestoneProcessor.process(reopenDto, testRepository, testContext());

            assertThat(result).isNotNull();
            assertThat(result.getState()).isEqualTo(Milestone.State.OPEN);
            assertThat(result.getClosedAt()).isNull();
        }

        @Test
        void shouldUpdateExistingMilestone() {
            // Create
            GitLabMilestoneDTO createDto = createDto(2, "active");
            milestoneProcessor.process(createDto, testRepository, testContext());
            eventListener.clear();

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
                    null,
                    null,
                    "2026-01-31T18:27:14Z",
                    "2026-02-15T10:00:00Z");
            Milestone result = milestoneProcessor.process(updateDto, testRepository, testContext());

            assertThat(result).isNotNull();
            assertThat(result.getTitle()).isEqualTo("v2.0.0 - Updated");
            assertThat(result.getDescription()).isEqualTo("Updated description");
            assertThat(result.getDueOn())
                    .isEqualTo(LocalDate.of(2026, 12, 31)
                            .atStartOfDay(ZoneOffset.UTC)
                            .toInstant());

            assertThat(eventListener.inRepository(ScmDomainEvent.MilestoneUpdated.class, testRepository.getId()))
                    .hasSize(1);
            assertThat(milestoneRepository.findAllByRepository_Id(testRepository.getId()))
                    .hasSize(1);
        }

        @Test
        @DisplayName("is idempotent — processing same DTO twice produces one milestone")
        void shouldBeIdempotent() {
            GitLabMilestoneDTO dto = createDto(2, "active");

            milestoneProcessor.process(dto, testRepository, testContext());
            milestoneProcessor.process(dto, testRepository, testContext());

            assertThat(milestoneRepository.findAllByRepository_Id(testRepository.getId()))
                    .hasSize(1);
        }

        @Test
        void shouldUseDeterministicIdForGroupMilestone() {
            GitLabMilestoneDTO dto = new GitLabMilestoneDTO(
                    99999L,
                    5,
                    "Group Milestone",
                    "Inherited",
                    "active",
                    null,
                    null,
                    null,
                    true,
                    null,
                    null,
                    null,
                    null);

            Milestone result = milestoneProcessor.process(dto, testRepository, testContext());

            assertThat(result).isNotNull();
            assertThat(result.getNativeId()).isNegative();
            assertThat(result.getNumber()).isEqualTo(-99999);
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
                    null,
                    null,
                    null);

            Milestone result = milestoneProcessor.process(dto, testRepository, testContext());

            assertThat(result).isNotNull();
            assertThat(result.getHtmlUrl())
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
                    null,
                    null,
                    null);

            Milestone result = milestoneProcessor.process(dto, testRepository, testContext());

            assertThat(result).isNotNull();
            assertThat(result.getHtmlUrl())
                    .isEqualTo("https://gitlab.lrz.de/hephaestustest/demo-repository/-/milestones/2");
        }

        @Test
        void shouldParseDueDate() {
            GitLabMilestoneDTO dto = new GitLabMilestoneDTO(
                    18066L, 2, "v2.0.0", null, "active", "2026-06-01", null, null, false, null, null, null, null);

            Milestone result = milestoneProcessor.process(dto, testRepository, testContext());

            assertThat(result).isNotNull();
            assertThat(result.getDueOn())
                    .isEqualTo(LocalDate.of(2026, 6, 1)
                            .atStartOfDay(ZoneOffset.UTC)
                            .toInstant());
        }

        @Test
        void shouldHandleNullDescription() {
            GitLabMilestoneDTO dto = createDto(2, "active");

            Milestone result = milestoneProcessor.process(dto, testRepository, testContext());

            assertThat(result).isNotNull();
            assertThat(result.getDescription()).isNull();
        }

        @Test
        void shouldHandleNullDueDate() {
            GitLabMilestoneDTO dto = new GitLabMilestoneDTO(
                    18066L, 2, "v2.0.0", null, "active", null, null, null, false, null, null, null, null);

            Milestone result = milestoneProcessor.process(dto, testRepository, testContext());

            assertThat(result).isNotNull();
            assertThat(result.getDueOn()).isNull();
        }

        @Test
        void shouldReturnNullForNullDto() {
            Milestone result = milestoneProcessor.process(null, testRepository, testContext());

            assertThat(result).isNull();
            assertThat(eventListener.inRepository(ScmDomainEvent.MilestoneCreated.class, testRepository.getId()))
                    .isEmpty();
        }

        @Test
        void shouldReturnNullForInvalidIid() {
            GitLabMilestoneDTO dto = new GitLabMilestoneDTO(
                    18066L, 0, "Invalid", null, "active", null, null, null, false, null, null, null, null);

            Milestone result = milestoneProcessor.process(dto, testRepository, testContext());

            assertThat(result).isNull();
        }

        @Test
        void shouldDefaultToOpenForNullState() {
            GitLabMilestoneDTO dto = new GitLabMilestoneDTO(
                    18066L, 2, "v2.0.0", null, null, null, null, null, false, null, null, null, null);

            Milestone result = milestoneProcessor.process(dto, testRepository, testContext());

            assertThat(result).isNotNull();
            assertThat(result.getState()).isEqualTo(Milestone.State.OPEN);
        }
    }

    @Nested
    class LateDelivery {

        private static final String EARLIER = "2026-02-01T10:00:00Z";
        private static final String LATER = "2026-02-02T10:00:00Z";

        private GitLabMilestoneDTO snapshot(String title, String state, int closedIssues, String updatedAt) {
            return new GitLabMilestoneDTO(
                    18070L, 9, title, null, state, null, null, null, false, closedIssues, 5, EARLIER, updatedAt);
        }

        private ProcessingContext hook() {
            return ProcessingContext.forWebhook(
                    testWorkspace.getId(), testRepository, "update", IdentityProviderType.GITLAB);
        }

        private Milestone stored() {
            return milestoneRepository
                    .findByNumberAndRepositoryId(9, testRepository.getId())
                    .orElseThrow();
        }

        @Test
        void shouldKeepTheNewerMilestoneWhenAnOlderHookArrivesLate() {
            milestoneProcessor.process(snapshot("Release", "closed", 4, LATER), testRepository, hook());
            Instant closedAt = stored().getClosedAt();
            eventListener.clear();

            milestoneProcessor.process(snapshot("Draft", "active", 1, EARLIER), testRepository, hook());

            assertThat(stored().getTitle()).isEqualTo("Release");
            assertThat(stored().getState()).isEqualTo(Milestone.State.CLOSED);
            assertThat(stored().getClosedAt()).isEqualTo(closedAt);
            assertThat(eventListener.inRepository(ScmDomainEvent.MilestoneUpdated.class, testRepository.getId()))
                    .isEmpty();
        }

        @Test
        void shouldKeepTheStoredMilestoneWhenAHookCarriesTheSameVersion() {
            milestoneProcessor.process(snapshot("Release", "closed", 4, LATER), testRepository, hook());

            milestoneProcessor.process(snapshot("Draft", "active", 1, LATER), testRepository, hook());

            assertThat(stored().getTitle()).isEqualTo("Release");
            assertThat(stored().getState()).isEqualTo(Milestone.State.CLOSED);
        }

        @Test
        void shouldRefreshTheCountsWhenASyncReadBegunAfterTheLastWriteCarriesTheSameVersion() {
            milestoneProcessor.process(snapshot("Release", "active", 1, LATER), testRepository, hook());
            ProcessingContext readAfterTheWrite =
                    testContext().withObservedAt(Instant.now().plusSeconds(1));

            milestoneProcessor.process(snapshot("Release", "active", 3, LATER), testRepository, readAfterTheWrite);

            assertThat(stored().getClosedIssuesCount()).isEqualTo(3);
        }

        @Test
        void shouldKeepTheStoredCountsWhenASyncReadBegunBeforeTheLastWriteCarriesTheSameVersion() {
            ProcessingContext readBeforeTheWrite =
                    testContext().withObservedAt(Instant.now().minusSeconds(60));
            milestoneProcessor.process(snapshot("Release", "active", 1, LATER), testRepository, hook());

            milestoneProcessor.process(snapshot("Release", "active", 3, LATER), testRepository, readBeforeTheWrite);

            assertThat(stored().getClosedIssuesCount()).isEqualTo(1);
        }
    }

    @Nested
    class GroupMilestoneFanOut {

        @Test
        void shouldFanOutGroupMilestoneToEveryRepoWhenProcessingOncePerRepo() {
            Repository secondRepo =
                    createRepository(246766L, "other-repository", FIXTURE_ORG_LOGIN + "/other-repository");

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
                    0,
                    0,
                    "2026-01-10T10:00:00Z",
                    "2026-01-10T10:00:00Z");

            Milestone first = milestoneProcessor.process(groupDto, testRepository, testContext());
            Milestone second = milestoneProcessor.process(
                    groupDto,
                    secondRepo,
                    ProcessingContext.forSync(testWorkspace.getId(), secondRepo, IdentityProviderType.GITLAB));

            assertThat(first).isNotNull();
            assertThat(second).isNotNull();
            assertThat(first.getId()).isNotEqualTo(second.getId());
            assertThat(milestoneRepository.findAllByRepository_Id(testRepository.getId()))
                    .hasSize(1);
            assertThat(milestoneRepository.findAllByRepository_Id(secondRepo.getId()))
                    .hasSize(1);
        }

        @Test
        void shouldUseDistinctNegativeNativeIdsWhenFanningOutSameGroupMilestone() {
            Repository secondRepo =
                    createRepository(246767L, "third-repository", FIXTURE_ORG_LOGIN + "/third-repository");

            GitLabMilestoneDTO groupDto = new GitLabMilestoneDTO(
                    42_001L,
                    8,
                    "Sprint 8",
                    null,
                    "active",
                    null,
                    null,
                    null,
                    true,
                    null,
                    null,
                    "2026-02-01T10:00:00Z",
                    "2026-02-01T10:00:00Z");

            Milestone first = milestoneProcessor.process(groupDto, testRepository, testContext());
            Milestone second = milestoneProcessor.process(
                    groupDto,
                    secondRepo,
                    ProcessingContext.forSync(testWorkspace.getId(), secondRepo, IdentityProviderType.GITLAB));

            // Both rows must carry the shared GitLab id …
            assertNotNull(first);
            assertThat(first.getNumber()).isEqualTo(-42_001);
            assertNotNull(second);
            assertThat(second.getNumber()).isEqualTo(-42_001);
            // … but different deterministic negative nativeIds so (provider_id, native_id) stays
            // unique.
            assertThat(first.getNativeId()).isNegative();
            assertThat(second.getNativeId()).isNegative();
            assertThat(first.getNativeId()).isNotEqualTo(second.getNativeId());
        }

        @Test
        void shouldPersistDescriptionAndDueOnWhenGroupMilestoneIsFannedOut() {
            // Gap 4 notes that description, due_on, and closed_at were NULL on most rows.
            // Verify all three survive the fan-out path.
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
                    5,
                    5,
                    "2026-03-01T10:00:00Z",
                    "2026-03-30T23:59:59Z");

            Milestone result = milestoneProcessor.process(groupDto, testRepository, testContext());

            assertThat(result).isNotNull();
            assertThat(result.getDescription()).isEqualTo("End-of-quarter milestone");
            assertThat(result.getDueOn())
                    .isEqualTo(LocalDate.of(2026, 3, 31)
                            .atStartOfDay(ZoneOffset.UTC)
                            .toInstant());
            assertThat(result.getState()).isEqualTo(Milestone.State.CLOSED);
            // closed_at is approximated from updatedAt on first transition to CLOSED — must not be
            // null.
            assertThat(result.getClosedAt()).isNotNull();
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
                    milestoneProcessor.process(dto, testRepository, testContext());
                }
            }

            assertThat(milestoneRepository.findAllByRepository_Id(testRepository.getId()))
                    .extracting(Milestone::getTitle)
                    .containsExactlyInAnyOrder("Project M1", "Group M1", "Parent M1");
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
            Milestone merged = Objects.requireNonNull(milestoneProcessor.process(group, testRepository, testContext()));
            merged.setNumber(1);
            merged.setNativeId(storedId);
            merged.setDescription("About the group's milestone");
            merged.setUpdatedAt(Instant.parse("2026-09-01T00:00:00Z"));
            milestoneRepository.saveAndFlush(merged);

            for (GitLabMilestoneDTO dto : groupFirst ? List.of(group, own) : List.of(own, group)) {
                milestoneProcessor.process(dto, testRepository, testContext());
            }

            assertThat(titleOf(501L)).isEqualTo("Project M1");
            assertThat(titleOf(502L)).isEqualTo("Group M1");
            assertThat(milestoneRepository.findByNativeIdOrNegativeNumber(
                            testRepository.getId(), testRepository.getProviderId(), 501L))
                    .get()
                    .extracting(Milestone::getDescription)
                    .isNull();
            assertThat(milestoneRepository.findAllByRepository_Id(testRepository.getId()))
                    .hasSize(2);
        }

        /** Earlier versions also stored the milestones of the group's other projects in every project. */
        @ParameterizedTest
        @ValueSource(longs = {501, -1})
        void shouldGiveARowThatShowsAnotherProjectsMilestoneBackToTheProject(long storedId) {
            GitLabMilestoneDTO other = milestone(504L, "Other M1", "/hephaestustest/other/-/milestones/1", false);
            Milestone mixed = Objects.requireNonNull(milestoneProcessor.process(other, testRepository, testContext()));
            mixed.setNativeId(storedId);
            mixed.setDescription("About the other project's milestone");
            mixed.setUpdatedAt(Instant.parse("2026-09-01T00:00:00Z"));
            milestoneRepository.saveAndFlush(mixed);

            milestoneProcessor.process(
                    milestone(501L, "Project M1", "/hephaestustest/demo-repository/-/milestones/1", false),
                    testRepository,
                    testContext());

            assertThat(milestoneRepository.findAllByRepository_Id(testRepository.getId()))
                    .singleElement()
                    .returns(501L, Milestone::getNativeId)
                    .returns("Project M1", Milestone::getTitle)
                    .returns(null, Milestone::getDescription);
        }

        private String titleOf(long gitLabId) {
            return milestoneRepository
                    .findByNativeIdOrNegativeNumber(testRepository.getId(), testRepository.getProviderId(), gitLabId)
                    .orElseThrow()
                    .getTitle();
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
                    0,
                    0,
                    "2026-01-10T10:00:00Z",
                    "2026-01-10T10:00:00Z");
        }

        private Repository createRepository(long nativeId, String name, String fullName) {
            Organization org = organizationRepository
                    .findByLoginIgnoreCaseAndProviderId(
                            FIXTURE_ORG_LOGIN, Objects.requireNonNull(gitlabProvider.getId()))
                    .orElseThrow(() -> new IllegalStateException("Test org not found"));

            Repository repo = new Repository();
            repo.setNativeId(nativeId);
            repo.setName(name);
            repo.setNameWithOwner(fullName);
            repo.setHtmlUrl("https://gitlab.lrz.de/" + fullName);
            repo.setVisibility(Repository.Visibility.PRIVATE);
            repo.setDefaultBranch("main");
            repo.setCreatedAt(testRepository.getCreatedAt());
            repo.setUpdatedAt(testRepository.getUpdatedAt());
            repo.setPushedAt(testRepository.getPushedAt());
            repo.setOrganization(org);
            repo.setProviderId(Objects.requireNonNull(gitlabProvider.getId()));
            return repositoryRepository.save(repo);
        }
    }

    @Nested
    class DeleteMethod {

        @Test
        @DisplayName("deletes milestone and publishes event")
        void shouldDeleteMilestone() {
            GitLabMilestoneDTO dto = createDto(2, "active");
            Milestone milestone = milestoneProcessor.process(dto, testRepository, testContext());
            eventListener.clear();

            assertNotNull(milestone);
            milestoneProcessor.delete(milestone.getId(), testContext());

            assertThat(milestoneRepository.findById(milestone.getId())).isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.MilestoneDeleted.class, testRepository.getId()))
                    .hasSize(1);
        }

        @Test
        void shouldHandleNullId() {
            assertThatCode(() -> milestoneProcessor.delete(null, testContext())).doesNotThrowAnyException();
        }

        @Test
        void shouldHandleNonExistentMilestone() {
            milestoneProcessor.delete(-999L, testContext());
            assertThat(eventListener.inRepository(ScmDomainEvent.MilestoneDeleted.class, testRepository.getId()))
                    .isEmpty();
        }
    }

    /** An issue or a merge request can name a milestone that no listing stored yet. */
    @Nested
    class FindOrCreateMethod {

        @Test
        void shouldStoreTheMilestoneOfAnItemOnceAndLetTheNextListingCompleteIt() {
            Milestone stored =
                    Objects.requireNonNull(milestoneProcessor.findOrCreate(ofItem("closed", false), testRepository));
            Milestone again =
                    Objects.requireNonNull(milestoneProcessor.findOrCreate(ofItem("closed", false), testRepository));

            assertThat(again.getId()).isEqualTo(stored.getId());
            assertThat(stored.getNativeId()).isEqualTo(18066L);
            assertThat(stored.getTitle()).isEqualTo("v2.0.0");
            assertThat(stored.getState()).isEqualTo(Milestone.State.CLOSED);
            assertThat(stored.getHtmlUrl()).endsWith("/hephaestustest/demo-repository/-/milestones/4");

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
                            2,
                            5,
                            "2026-01-01T00:00:00Z",
                            "2026-02-01T00:00:00Z"),
                    testRepository,
                    testContext());

            Milestone listed = milestoneRepository
                    .findByNumberAndRepositoryId(4, testRepository.getId())
                    .orElseThrow();
            assertThat(listed.getId()).isEqualTo(stored.getId());
            assertThat(listed.getDescription()).isEqualTo("The second version");
            assertThat(listed.getUpdatedAt()).isEqualTo(Instant.parse("2026-02-01T00:00:00Z"));
            assertThat(listed.getClosedAt()).isEqualTo(Instant.parse("2026-02-01T00:00:00Z"));
            assertThat(listed.getOpenIssuesCount()).isEqualTo(3);
        }

        @Test
        void shouldGiveAGroupMilestoneOfAnItemTheIdThatTheListingGivesIt() {
            Milestone stored =
                    Objects.requireNonNull(milestoneProcessor.findOrCreate(ofItem("active", true), testRepository));

            milestoneProcessor.process(ofItem("active", true), testRepository, testContext());

            assertThat(milestoneRepository.findAllByRepository_Id(testRepository.getId()))
                    .singleElement()
                    .returns(stored.getId(), Milestone::getId)
                    .returns(stored.getNativeId(), Milestone::getNativeId)
                    .returns(-18066, Milestone::getNumber);
            assertThat(stored.getNativeId()).isNegative();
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
                    null,
                    null,
                    null);
        }
    }

    // Helpers

    private GitLabMilestoneDTO createDto(int iid, String state) {
        return new GitLabMilestoneDTO(
                18066L, iid, "v2.0.0", null, state, null, null, null, false, null, null, null, null);
    }

    // Test Data Setup

    private void setupTestData() {
        gitlabProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")));

        Organization org = new Organization();
        org.setNativeId(1L);
        org.setLogin(FIXTURE_ORG_LOGIN);
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("HephaestusTest");
        org.setAvatarUrl("");
        org.setHtmlUrl("https://gitlab.lrz.de/hephaestustest");
        org.setProviderId(Objects.requireNonNull(gitlabProvider.getId()));
        org = organizationRepository.save(org);

        testRepository = new Repository();
        testRepository.setNativeId(246765L);
        testRepository.setName("demo-repository");
        testRepository.setNameWithOwner(FIXTURE_REPO_FULL_NAME);
        testRepository.setHtmlUrl("https://gitlab.lrz.de/hephaestustest/demo-repository");
        testRepository.setVisibility(Repository.Visibility.PRIVATE);
        testRepository.setDefaultBranch("main");
        testRepository.setCreatedAt(Instant.now());
        testRepository.setUpdatedAt(Instant.now());
        testRepository.setPushedAt(Instant.now());
        testRepository.setOrganization(org);
        testRepository.setProviderId(Objects.requireNonNull(gitlabProvider.getId()));
        testRepository = repositoryRepository.save(testRepository);

        testWorkspace = new Workspace();
        testWorkspace.setWorkspaceSlug("hephaestus-test-gitlab");
        testWorkspace.setDisplayName("HephaestusTest GitLab");
        testWorkspace.resume();
        testWorkspace.setPublicActivityEnabled(true);
        testWorkspace.setOrganizationId(org.getId());
        testWorkspace.setAccountLogin(FIXTURE_ORG_LOGIN);
        testWorkspace.setAccountType(AccountType.ORG);
        testWorkspace = workspaceRepository.save(testWorkspace);
    }
}
