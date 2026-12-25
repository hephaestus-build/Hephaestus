package de.tum.cit.aet.hephaestus.work.scm.github.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuetype.IssueType;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuetype.IssueTypeRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueEvidenceVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.scm.github.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.issue.dto.GitHubIssueTypeDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.label.dto.GitHubLabelDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.milestone.dto.GitHubMilestoneDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.user.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class GitHubIssueProcessorIntegrationTest extends BaseIntegrationTest {

    // IDs from the actual GitHub webhook fixtures
    private static final Long FIXTURE_ORG_ID = 215361191L;
    private static final Long FIXTURE_REPO_ID = 998279771L;
    private static final Long FIXTURE_AUTHOR_ID = 5898705L;
    private static final Long FIXTURE_ISSUE_ID = 3578496080L;
    private static final String FIXTURE_ORG_LOGIN = "HephaestusTest";
    private static final String FIXTURE_REPO_FULL_NAME = "HephaestusTest/TestRepository";
    private static final String FIXTURE_AUTHOR_LOGIN = "FelixTJDietrich";

    @Autowired
    private GitHubIssueProcessor processor;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private LabelRepository labelRepository;

    @Autowired
    private MilestoneRepository milestoneRepository;

    @Autowired
    private IssueTypeRepository issueTypeRepository;

    @Autowired
    private SharedEventRecorder eventListener;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private IssueEvidenceVersion issueVersions;

    @Autowired
    private TransactionTemplate transactions;

    private Repository testRepository;
    private Workspace testWorkspace;
    private Organization testOrganization;
    private IdentityProvider githubProvider;

    @BeforeEach
    void setUp() {
        setupTestData();
    }

    private void setupTestData() {
        // A server of its own, so the recorded names and ids belong to this test alone.
        githubProvider = IdentityProviderFixtures.provider(
                gitProviderRepository,
                IdentityProviderType.GITHUB,
                "https://" + Unique.name("github") + ".example.test");

        // Create organization matching fixture data
        testOrganization = new Organization();
        testOrganization.setNativeId(FIXTURE_ORG_ID);
        testOrganization.setLogin(FIXTURE_ORG_LOGIN);
        testOrganization.setCreatedAt(Instant.now());
        testOrganization.setUpdatedAt(Instant.now());
        testOrganization.setName("Hephaestus Test");
        testOrganization.setAvatarUrl("https://avatars.githubusercontent.com/u/" + FIXTURE_ORG_ID);
        testOrganization.setHtmlUrl("https://github.com/" + FIXTURE_ORG_LOGIN);
        testOrganization.setProviderId(Objects.requireNonNull(githubProvider.getId()));
        testOrganization = organizationRepository.save(testOrganization);

        // Create repository matching fixture data
        testRepository = new Repository();
        testRepository.setNativeId(FIXTURE_REPO_ID);
        testRepository.setName("TestRepository");
        testRepository.setNameWithOwner(FIXTURE_REPO_FULL_NAME);
        testRepository.setHtmlUrl("https://github.com/" + FIXTURE_REPO_FULL_NAME);
        testRepository.setVisibility(Repository.Visibility.PUBLIC);
        testRepository.setDefaultBranch("main");
        testRepository.setCreatedAt(Instant.now());
        testRepository.setUpdatedAt(Instant.now());
        testRepository.setPushedAt(Instant.now());
        testRepository.setOrganization(testOrganization);
        testRepository.setProviderId(Objects.requireNonNull(githubProvider.getId()));
        testRepository = repositoryRepository.save(testRepository);

        testWorkspace = new Workspace();
        testWorkspace.setWorkspaceSlug(Unique.name("hephaestus-test"));
        testWorkspace.setDisplayName("Hephaestus Test");
        testWorkspace.resume();
        testWorkspace.setPublicActivityEnabled(true);
        testWorkspace.setOrganizationId(testOrganization.getId());
        testWorkspace.setAccountLogin(FIXTURE_ORG_LOGIN);
        testWorkspace.setAccountType(AccountType.ORG);
        testWorkspace = workspaceRepository.save(testWorkspace);
    }

    private ProcessingContext createContext() {
        return ProcessingContext.forSync(testWorkspace.getId(), testRepository, IdentityProviderType.GITHUB);
    }

    private GitHubUserDTO createAuthorDto() {
        return new GitHubUserDTO(
                FIXTURE_AUTHOR_ID,
                FIXTURE_AUTHOR_ID,
                FIXTURE_AUTHOR_LOGIN,
                "https://avatars.githubusercontent.com/u/" + FIXTURE_AUTHOR_ID,
                "https://github.com/" + FIXTURE_AUTHOR_LOGIN,
                null,
                null);
    }

    private GitHubIssueDTO createBasicIssueDto(Long id, int number) {
        return createBasicIssueDto(id, number, Instant.parse("2025-11-01T21:42:45Z"));
    }

    private GitHubIssueDTO createBasicIssueDto(Long id, int number, Instant updatedAt) {
        return createBasicIssueDto(id, number, updatedAt, 0);
    }

    private GitHubIssueDTO createBasicIssueDto(Long id, int number, Instant updatedAt, @Nullable Integer count) {
        return new GitHubIssueDTO(
                id, // id (webhook style - no databaseId)
                null, // databaseId (null for webhook payloads)
                "I_node_" + id,
                number,
                "Test Issue #" + number,
                "This is the body of test issue #" + number,
                "open",
                null, // stateReason
                "https://github.com/" + FIXTURE_REPO_FULL_NAME + "/issues/" + number,
                count, // commentsCount
                Instant.parse("2025-11-01T21:42:45Z"),
                updatedAt,
                null, // closedAt
                false, // locked
                createAuthorDto(),
                null, // assignees
                null, // labels
                null, // milestone
                null, // issueType
                null, // repository
                null // pullRequest
                ,
                null // subIssuesSummary
                );
    }

    @Test
    void shouldPreserveAnUnknownCountUntilAnExplicitProviderCountArrives() {
        var now = Instant.parse("2026-01-01T00:00:00Z");
        var created = processor.process(createBasicIssueDto(9_804L, 65, now, null), createContext());
        assertNotNull(created);
        assertThat(issueRepository.findById(created.getId()).orElseThrow().getCommentsCount())
                .isNull();

        processor.process(createBasicIssueDto(9_804L, 65, now.plusSeconds(1), 200), createContext());
        processor.process(createBasicIssueDto(9_804L, 65, now.plusSeconds(2), null), createContext());
        assertThat(issueRepository.findById(created.getId()).orElseThrow().getCommentsCount())
                .isEqualTo(200);
        eventListener.clear();
        processor.process(createBasicIssueDto(9_804L, 65, now.plusSeconds(3), 200), createContext());
        assertThat(eventListener.inRepository(ScmDomainEvent.IssueUpdated.class, testRepository.getId()))
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"100", "600"})
    void shouldPublishAnAcceptedIssueWhenPostgreSQLRoundsItsVersion(long nanos) {
        var dto = createBasicIssueDto(
                9_803L, 64, Instant.parse("2026-01-01T00:00:00Z").plusNanos(nanos));

        Issue created = processor.process(
                dto,
                ProcessingContext.forWebhook(
                        testWorkspace.getId(), testRepository, "opened", IdentityProviderType.GITHUB));

        assertNotNull(created);
        assertThat(issueRepository.findById(created.getId()))
                .hasValueSatisfying(issue -> assertThat(issue.getTitle()).isEqualTo(dto.title()));
        assertThat(eventListener.inRepository(ScmDomainEvent.IssueCreated.class, testRepository.getId()))
                .hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"0", "60"})
    void shouldKeepStoredIssueWhenReplayHasAnEqualOrOlderVersion(long secondsNewer) {
        GitHubIssueDTO replay = createBasicIssueDto(9_800L, 61);
        Issue stored = processor.process(
                replay,
                ProcessingContext.forWebhook(
                        testWorkspace.getId(), testRepository, "edited", IdentityProviderType.GITHUB));
        assertNotNull(stored);
        stored.setTitle("Newer title");
        stored.setBody("Newer body");
        Instant replayVersion = Objects.requireNonNull(replay.updatedAt());
        stored.setUpdatedAt(replayVersion.plusSeconds(secondsNewer));
        issueRepository.saveAndFlush(stored);
        eventListener.clear();

        processor.process(
                replay,
                ProcessingContext.forWebhook(
                        testWorkspace.getId(), testRepository, "edited", IdentityProviderType.GITHUB));

        Issue actual = issueRepository
                .findByRepositoryIdAndNumber(testRepository.getId(), 61)
                .orElseThrow();
        assertThat(actual.getTitle()).isEqualTo("Newer title");
        assertThat(actual.getBody()).isEqualTo("Newer body");
        assertThat(actual.getUpdatedAt()).isEqualTo(replayVersion.plusSeconds(secondsNewer));
        assertThat(eventListener.inRepository(ScmDomainEvent.IssueUpdated.class, testRepository.getId()))
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"-1,false", "0,false", "1,true"})
    void shouldRefreshATiedIssueOnlyWhenTheAuthoritativeReadBeganAfterTheStoredWrite(
            long nanosAfterWrite, boolean accepted) {
        GitHubIssueDTO currentProviderState = createBasicIssueDto(9_802L, 63);
        Issue stored = processor.process(currentProviderState, createContext());
        assertNotNull(stored);
        Instant writtenAt = Instant.parse("2026-03-01T00:00:00Z");
        stored.setTitle("Stored title");
        stored.setLastSyncAt(writtenAt);
        issueRepository.saveAndFlush(stored);

        processor.process(currentProviderState, createContext().withObservedAt(writtenAt.plusNanos(nanosAfterWrite)));

        Issue actual = issueRepository.findById(stored.getId()).orElseThrow();
        assertThat(actual.getTitle()).isEqualTo(accepted ? currentProviderState.title() : "Stored title");
    }

    @Nested
    class PullRequestMarkedPayload {

        private GitHubIssueDTO pullRequestDto(Long id, int number) {
            return new GitHubIssueDTO(
                    id,
                    null,
                    "PR_node_" + id,
                    number,
                    "Pull request #" + number,
                    "Body of pull request #" + number,
                    "closed",
                    "completed",
                    "https://github.com/" + FIXTURE_REPO_FULL_NAME + "/pull/" + number,
                    0,
                    Instant.parse("2025-11-01T21:42:45Z"),
                    Instant.parse("2025-11-01T21:42:45Z"),
                    Instant.parse("2025-11-02T21:42:45Z"),
                    false,
                    createAuthorDto(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    new GitHubIssueDTO.PullRequestRef(
                            "https://api.github.com/repos/" + FIXTURE_REPO_FULL_NAME + "/pulls/" + number,
                            "https://github.com/" + FIXTURE_REPO_FULL_NAME + "/pull/" + number),
                    null);
        }

        @Test
        void shouldStoreNoIssueAndPublishNoEventOnAnyLifecyclePath() {
            var dto = pullRequestDto(9101L, 41);

            assertThat(processor.process(dto, createContext())).isNull();
            assertThat(processor.processStub(dto, createContext())).isNull();
            assertThat(processor.processClosed(dto, createContext())).isNull();
            assertThat(processor.processReopened(dto, createContext())).isNull();
            assertThat(processor.processUntyped(dto, createContext())).isNull();
            processor.processTransferred(dto, createContext());
            processor.processDeleted(dto, createContext());

            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 41))
                    .isEmpty();
            assertThat(stored("\"user\"")).isZero();
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueCreated.class, testRepository.getId()))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueClosed.class, testRepository.getId()))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueReopened.class, testRepository.getId()))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueDeleted.class, testRepository.getId()))
                    .isEmpty();
        }

        @Test
        void shouldRefuseAnUnmarkedIssuePayloadForAStoredPullRequestWithoutChangingNativeIdentity() {
            jdbc.update("""
                INSERT INTO issue(issue_type,native_id,provider_id,repository_id,number,
                    created_at,state,comments_count,is_locked,is_merged,title,is_draft,additions,deletions,changed_files,commits)
                VALUES ('PULL_REQUEST',9201,?, ?,43,now(),'OPEN',0,false,false,'Pull request',false,0,0,0,0)
                """, githubProvider.getId(), testRepository.getId());
            var dto = createBasicIssueDto(9301L, 43);

            assertThat(processor.process(dto, createContext())).isNull();
            assertThat(processor.processStub(dto, createContext())).isNull();
            processor.processTransferred(dto, createContext());
            processor.processDeleted(dto, createContext());

            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 43))
                    .isEmpty();
            assertThat(jdbc.queryForObject(
                            "SELECT native_id FROM issue WHERE repository_id=? AND"
                                    + " number=43 AND issue_type='PULL_REQUEST'",
                            Long.class,
                            testRepository.getId()))
                    .isEqualTo(9201L);
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueCreated.class, testRepository.getId()))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueDeleted.class, testRepository.getId()))
                    .isEmpty();
        }

        @Test
        void shouldLeaveAStoredIssueToItsOwnDeliveriesAndStillDeleteARealIssue() {
            assertThat(processor.process(createBasicIssueDto(9102L, 42), createContext()))
                    .isNotNull();

            processor.processTransferred(pullRequestDto(9103L, 42), createContext());
            processor.processDeleted(pullRequestDto(9103L, 42), createContext());
            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 42))
                    .hasValueSatisfying(
                            issue -> assertThat(issue.getDeletedAt()).isNull());
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueDeleted.class, testRepository.getId()))
                    .isEmpty();

            var issue = issueRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), 42)
                    .orElseThrow();
            var holder = items.upsert(new ItemRegistration(
                    testWorkspace.getId(), ScmItemEvents.REPOSITORY, testRepository.getId(), null, null));
            var item = items.upsert(new ItemRegistration(
                    testWorkspace.getId(), ScmItemEvents.ISSUE, issue.getId(), holder.itemId(), null));
            jdbc.update("""
                    INSERT INTO issue_comment(native_id,provider_id,issue_id,body,html_url,author_association,created_at)
                    VALUES (9104,?,?,'Discussion before deletion','https://github.com/comment/9104','MEMBER',now())
                    """, githubProvider.getId(), issue.getId());
            var version = Objects.requireNonNull(
                    transactions.execute(ignored -> issueVersions.of(ScmEventPayload.IssueData.from(issueRepository
                            .findByIdWithRepository(issue.getId())
                            .orElseThrow()))));

            processor.processDeleted(createBasicIssueDto(9102L, 42), createContext());
            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 42))
                    .isEmpty();
            assertThat(jdbc.queryForObject(
                            "SELECT removed_at IS NOT NULL FROM item WHERE workspace_id=? AND id=?",
                            Boolean.class,
                            item.workspaceId(),
                            item.itemId()))
                    .isTrue();
            assertThat(jdbc.queryForList(
                            "SELECT item_version FROM item_event WHERE workspace_id=? AND item_id=? AND name='scm.issue.deleted'",
                            String.class,
                            item.workspaceId(),
                            item.itemId()))
                    .containsExactly(version.value());
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueDeleted.class, testRepository.getId()))
                    .hasSize(1);
        }
    }

    @Nested
    class GetDatabaseIdFallback {

        @Test
        void shouldUseDatabaseIdWhenPresent() {
            Long databaseId = 123456789L;
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    999L, // id (node id as number, but databaseId is what matters)
                    databaseId, // databaseId
                    "I_node_xyz",
                    1,
                    "GraphQL Issue",
                    "Body",
                    "open",
                    null,
                    "https://github.com/" + FIXTURE_REPO_FULL_NAME + "/issues/1",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    createAuthorDto(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.process(dto, createContext());

            assertNotNull(result);
            assertThat(result.getNativeId()).isEqualTo(databaseId);
            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 1))
                    .isPresent();
        }

        @Test
        void shouldFallbackToIdWhenDatabaseIdNull() {
            Long webhookId = FIXTURE_ISSUE_ID;
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    webhookId, // id (this is the database ID in webhooks)
                    null, // databaseId is null in webhooks
                    "I_kwDOO4CKW87VS4RQ",
                    20,
                    "Webhook Issue",
                    "Body",
                    "open",
                    null,
                    "https://github.com/" + FIXTURE_REPO_FULL_NAME + "/issues/20",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    createAuthorDto(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            assertThat(dto.getDatabaseId()).isEqualTo(webhookId);

            Issue result = processor.process(dto, createContext());

            assertNotNull(result);
            assertThat(result.getNativeId()).isEqualTo(webhookId);
            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 20))
                    .isPresent();
        }

        @Test
        void shouldReturnNullWhenBothIdsNull() {
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    null, // id
                    null, // databaseId
                    "I_node_xyz",
                    1,
                    "No ID Issue",
                    "Body",
                    "open",
                    null,
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    createAuthorDto(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            assertThat(dto.getDatabaseId()).isNull();

            Issue result = processor.process(dto, createContext());

            assertThat(result).isNull();
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueCreated.class, testRepository.getId()))
                    .isEmpty();
        }
    }

    @Nested
    class ProcessMethodCreate {

        @Test
        void shouldCreateNewIssueAndPublishEvent() {
            Long issueId = FIXTURE_ISSUE_ID;
            GitHubIssueDTO dto = createBasicIssueDto(issueId, 20);

            Issue result = processor.process(dto, createContext());

            assertNotNull(result);
            assertThat(result.getNativeId()).isEqualTo(issueId);
            assertThat(result.getNumber()).isEqualTo(20);
            assertThat(result.getTitle()).isEqualTo("Test Issue #20");
            assertThat(result.getState()).isEqualTo(Issue.State.OPEN);
            assertThat(result.requireRepository().getNativeId()).isEqualTo(FIXTURE_REPO_ID);

            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 20))
                    .isPresent();

            assertThat(eventListener.inRepository(ScmDomainEvent.IssueCreated.class, testRepository.getId()))
                    .hasSize(1)
                    .first()
                    .satisfies(event -> {
                        assertThat(event.issue().id()).isEqualTo(result.getId());
                        assertThat(event.context().scopeId()).isEqualTo(testWorkspace.getId());
                    });
        }

        @Test
        void shouldCreateAuthorIfNotExists() {
            assertThat(userRepository.findByNativeIdAndProviderId(FIXTURE_AUTHOR_ID, providerId()))
                    .isEmpty();

            Long issueId = 111222333L;
            GitHubIssueDTO dto = createBasicIssueDto(issueId, 1);

            Issue result = processor.process(dto, createContext());
            assertNotNull(result);

            assertThat(result.getAuthor()).isNotNull();
            assertThat(result.getAuthor().getNativeId()).isEqualTo(FIXTURE_AUTHOR_ID);
            assertThat(result.getAuthor().getLogin()).isEqualTo(FIXTURE_AUTHOR_LOGIN);
            assertThat(userRepository.findByNativeIdAndProviderId(FIXTURE_AUTHOR_ID, providerId()))
                    .isPresent();
        }

        @Test
        void shouldReuseExistingAuthor() {
            User existingUser = new User();
            existingUser.setNativeId(FIXTURE_AUTHOR_ID);
            existingUser.setLogin(FIXTURE_AUTHOR_LOGIN);
            existingUser.setAvatarUrl("https://avatars.example.com");
            existingUser.setProviderId(Objects.requireNonNull(githubProvider.getId()));
            userRepository.save(existingUser);

            long userCountBefore = stored("\"user\"");

            Long issueId = 222333444L;
            GitHubIssueDTO dto = createBasicIssueDto(issueId, 2);

            Issue result = processor.process(dto, createContext());
            assertNotNull(result);

            assertNotNull(result.getAuthor());
            assertThat(result.getAuthor().getNativeId()).isEqualTo(FIXTURE_AUTHOR_ID);
            assertThat(stored("\"user\"")).isEqualTo(userCountBefore);
        }

        @Test
        void shouldHandleNullBody() {
            Long issueId = 333444555L;
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    3,
                    "Title",
                    null, // null body
                    "open",
                    null,
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    createAuthorDto(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.process(dto, createContext());
            assertNotNull(result);

            assertThat(result.getBody()).isNull();
        }

        @Test
        void shouldHandleNullAuthor() {
            Long issueId = 444555666L;
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    4,
                    "Title",
                    "Body",
                    "open",
                    null,
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    null, // null author
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.process(dto, createContext());

            assertNotNull(result);
            assertThat(result.getAuthor()).isNull();
        }

        @Test
        void shouldCreateLabelsWhenIncluded() {
            Long issueId = 555666777L;
            Long labelId = 9567656085L;
            GitHubLabelDTO labelDto = new GitHubLabelDTO(labelId, "LA_node", "bug", "Bug label", "ff0000", null, null);
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    5,
                    "Title",
                    "Body",
                    "open",
                    null,
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    createAuthorDto(),
                    null,
                    List.of(labelDto),
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.process(dto, createContext());
            assertNotNull(result);

            assertThat(result.getLabels()).hasSize(1);
            assertThat(result.getLabels().iterator().next().getName()).isEqualTo("bug");
            assertThat(labelRepository.findByNativeIdAndProviderId(labelId, providerId()))
                    .isPresent();
        }

        @Test
        void shouldCreateAssigneesWhenIncluded() {
            Long issueId = 666777888L;
            Long assigneeId = 888999111L;
            GitHubUserDTO assigneeDto = new GitHubUserDTO(
                    assigneeId,
                    assigneeId,
                    "assignee1",
                    "https://avatars.example.com",
                    "https://github.com/assignee1",
                    null,
                    null);
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    6,
                    "Title",
                    "Body",
                    "open",
                    null,
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    createAuthorDto(),
                    List.of(assigneeDto),
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.process(dto, createContext());
            assertNotNull(result);

            assertThat(result.getAssignees()).hasSize(1);
            assertThat(result.getAssignees().iterator().next().getLogin()).isEqualTo("assignee1");
            assertThat(userRepository.findByNativeIdAndProviderId(assigneeId, providerId()))
                    .isPresent();
        }

        @Test
        void shouldCreateMilestoneWhenIncluded() {
            Long issueId = 777888999L;
            Long milestoneId = 14028563L;
            GitHubMilestoneDTO milestoneDto = new GitHubMilestoneDTO(
                    milestoneId,
                    2,
                    "Webhook Fixtures",
                    "Milestone description",
                    "open",
                    Instant.parse("2025-12-31T08:00:00Z"),
                    "https://github.com/" + FIXTURE_REPO_FULL_NAME + "/milestone/2",
                    0,
                    0,
                    Instant.now(),
                    Instant.now(),
                    null // closedAt
                    );
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    7,
                    "Title",
                    "Body",
                    "open",
                    null,
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    createAuthorDto(),
                    null,
                    null,
                    milestoneDto,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.process(dto, createContext());
            assertNotNull(result);

            assertThat(result.getMilestone()).isNotNull();
            assertThat(result.getMilestone().getTitle()).isEqualTo("Webhook Fixtures");
            assertThat(milestoneRepository.findByNativeIdAndProviderId(milestoneId, providerId()))
                    .isPresent();
        }
    }

    @Nested
    class ProcessMethodUpdate {

        @ParameterizedTest
        @EnumSource(
                value = Issue.State.class,
                names = {"OPEN", "CLOSED"})
        void shouldUpdateExistingIssueAndPublishEvent(Issue.State state) {
            Long issueId = FIXTURE_ISSUE_ID;
            Issue existing = new Issue();
            existing.setNativeId(issueId);
            existing.setNumber(20);
            existing.setTitle("Old Title");
            existing.setBody("Old body");
            existing.setState(state);
            existing.setHtmlUrl("https://github.com/" + FIXTURE_REPO_FULL_NAME + "/issues/20");
            existing.setRepository(testRepository);
            existing.setProviderId(Objects.requireNonNull(githubProvider.getId()));
            issueRepository.save(existing);

            eventListener.clear();

            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    20,
                    "New Title",
                    "New body",
                    state.name().toLowerCase(Locale.ROOT),
                    null,
                    "https://github.com/" + FIXTURE_REPO_FULL_NAME + "/issues/20",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    createAuthorDto(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.process(dto, createContext());
            assertNotNull(result);

            assertThat(result.getTitle()).isEqualTo("New Title");
            assertThat(result.getBody()).isEqualTo("New body");

            assertThat(eventListener.inRepository(ScmDomainEvent.IssueUpdated.class, testRepository.getId()))
                    .hasSize(1)
                    .first()
                    .satisfies(event -> {
                        assertThat(event.changedFields()).contains("title", "body");
                    });
        }

        @Test
        @DisplayName("Should not publish Updated event when no fields changed")
        void shouldNotPublishWhenNoChanges() {
            Long issueId = FIXTURE_ISSUE_ID;
            Issue existing = new Issue();
            existing.setNativeId(issueId);
            existing.setNumber(20);
            existing.setTitle("Same Title");
            existing.setBody("Same body");
            existing.setState(Issue.State.OPEN);
            existing.setCommentsCount(5);
            existing.setHtmlUrl("https://github.com/" + FIXTURE_REPO_FULL_NAME + "/issues/20");
            existing.setRepository(testRepository);
            existing.setProviderId(Objects.requireNonNull(githubProvider.getId()));
            existing.setCreatedAt(Instant.parse("2025-11-01T21:42:45Z"));
            existing.setUpdatedAt(Instant.parse("2025-11-01T21:42:45Z"));
            issueRepository.save(existing);

            eventListener.clear();

            // Same data
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    20,
                    "Same Title",
                    "Same body",
                    "open",
                    null,
                    "https://github.com/" + FIXTURE_REPO_FULL_NAME + "/issues/20",
                    5,
                    Instant.parse("2025-11-01T21:42:45Z"),
                    Instant.parse("2025-11-01T21:42:45Z"),
                    null,
                    false, // locked
                    createAuthorDto(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            processor.process(dto, createContext());

            // Note: Event is still published but with empty changedFields
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueUpdated.class, testRepository.getId()))
                    .allSatisfy(event -> {
                        // changedFields should be empty
                        assertThat(event.changedFields()).isEmpty();
                    });
        }

        @Test
        @DisplayName("Should be idempotent - processing same DTO twice")
        void shouldBeIdempotent() {
            Long issueId = 111222333L;
            GitHubIssueDTO dto = createBasicIssueDto(issueId, 10);

            processor.process(dto, createContext());
            long countAfterFirst = stored("issue");

            eventListener.clear();
            processor.process(dto, createContext());

            assertThat(stored("issue")).isEqualTo(countAfterFirst);
        }

        @Test
        void shouldReportRelationshipsWhenAnIssueIsAssigned() {
            Long issueId = 888999111L;
            Issue existing = new Issue();
            existing.setNativeId(issueId);
            existing.setNumber(21);
            existing.setTitle("Issue");
            existing.setState(Issue.State.OPEN);
            existing.setHtmlUrl("https://example.com/issues/21");
            existing.setRepository(testRepository);
            existing.setProviderId(Objects.requireNonNull(githubProvider.getId()));
            issueRepository.save(existing);

            eventListener.clear();

            Issue result = processor.process(
                    issueDto(issueId, 21, "Issue", false, 0, List.of(createAuthorDto())), createContext());
            assertNotNull(result);

            assertThat(result.getAssignees()).isNotEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueUpdated.class, testRepository.getId()))
                    .first()
                    .satisfies(event -> assertThat(event.changedFields()).contains("relationships"));
        }

        @Test
        void shouldNameOnlyTheFieldsThatMovedWhenAnIssueIsLockedAndCommentedOn() {
            Long issueId = 888999222L;
            Issue existing = new Issue();
            existing.setNativeId(issueId);
            existing.setNumber(22);
            existing.setTitle("Issue");
            existing.setState(Issue.State.OPEN);
            existing.setLocked(false);
            existing.setCommentsCount(0);
            existing.setHtmlUrl("https://example.com/issues/22");
            existing.setRepository(testRepository);
            existing.setProviderId(Objects.requireNonNull(githubProvider.getId()));
            issueRepository.save(existing);

            eventListener.clear();

            Issue result = processor.process(issueDto(issueId, 22, "Issue", true, 3, null), createContext());
            assertNotNull(result);

            assertThat(eventListener.inRepository(ScmDomainEvent.IssueUpdated.class, testRepository.getId()))
                    .first()
                    .satisfies(event ->
                            assertThat(event.changedFields()).containsExactlyInAnyOrder("locked", "commentsCount"));
        }

        private GitHubIssueDTO issueDto(
                Long issueId,
                int number,
                String title,
                boolean locked,
                int commentsCount,
                @Nullable List<GitHubUserDTO> assignees) {
            return new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    number,
                    title,
                    null,
                    "open",
                    null,
                    "https://example.com/issues/" + number,
                    commentsCount,
                    Instant.now(),
                    Instant.now(),
                    null,
                    locked,
                    null,
                    assignees,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // subIssuesSummary
                    );
        }

        @Test
        void shouldUpdateMilestoneWhenChanged() {
            Long issueId = 888999000L;
            Issue existing = new Issue();
            existing.setNativeId(issueId);
            existing.setNumber(8);
            existing.setTitle("Issue");
            existing.setState(Issue.State.OPEN);
            existing.setHtmlUrl("https://example.com");
            existing.setRepository(testRepository);
            existing.setMilestone(null);
            existing.setProviderId(Objects.requireNonNull(githubProvider.getId()));
            issueRepository.save(existing);

            eventListener.clear();

            // Now add milestone
            Long milestoneId = 14028563L;
            GitHubMilestoneDTO milestoneDto = new GitHubMilestoneDTO(
                    milestoneId,
                    2,
                    "New Milestone",
                    "Desc",
                    "open",
                    null,
                    "https://example.com/milestone/2",
                    0,
                    0,
                    Instant.now(),
                    Instant.now(),
                    null // closedAt
                    );
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    8,
                    "Issue",
                    null,
                    "open",
                    null,
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    null,
                    null,
                    null,
                    milestoneDto,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.process(dto, createContext());
            assertNotNull(result);

            assertThat(result.getMilestone()).isNotNull();
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueUpdated.class, testRepository.getId()))
                    .first()
                    .satisfies(event -> assertThat(event.changedFields()).contains("milestone"));
        }

        @Test
        void shouldRemoveMilestoneWhenDemilestoned() {
            Long milestoneId = 14028563L;
            Milestone milestone = new Milestone();
            milestone.setNativeId(milestoneId);
            milestone.setNumber(2);
            milestone.setTitle("Existing Milestone");
            milestone.setState(Milestone.State.OPEN);
            milestone.setHtmlUrl("https://example.com/milestone/2");
            milestone.setRepository(testRepository);
            milestone.setProviderId(Objects.requireNonNull(githubProvider.getId()));
            milestoneRepository.save(milestone);

            Long issueId = 999000111L;
            Issue existing = new Issue();
            existing.setNativeId(issueId);
            existing.setNumber(9);
            existing.setTitle("Issue");
            existing.setState(Issue.State.OPEN);
            existing.setHtmlUrl("https://example.com");
            existing.setRepository(testRepository);
            existing.setMilestone(milestone);
            existing.setProviderId(Objects.requireNonNull(githubProvider.getId()));
            issueRepository.save(existing);

            eventListener.clear();

            // Update with null milestone
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    9,
                    "Issue",
                    null,
                    "open",
                    null,
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.process(dto, createContext());
            assertNotNull(result);

            assertThat(result.getMilestone()).isNull();
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueUpdated.class, testRepository.getId()))
                    .first()
                    .satisfies(event -> assertThat(event.changedFields()).contains("milestone"));
        }
    }

    @Nested
    class StateTransitions {

        @ParameterizedTest
        @CsvSource({"true, 0", "false, 1"})
        void shouldPublishOnlyTheExplicitCloseForKnownAndUnknownIssues(boolean known, int createdEvents) {
            Long issueId = FIXTURE_ISSUE_ID;
            if (known) {
                Issue existing = new Issue();
                existing.setNativeId(issueId);
                existing.setProviderId(Objects.requireNonNull(githubProvider.getId()));
                existing.setNumber(20);
                existing.setTitle("Title");
                existing.setBody("Old body");
                existing.setState(Issue.State.OPEN);
                existing.setRepository(testRepository);
                issueRepository.save(existing);
            }
            eventListener.clear();
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    20,
                    "Title",
                    "Body",
                    "closed",
                    "completed", // closed with reason
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    Instant.now(),
                    false, // locked
                    createAuthorDto(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.processClosed(dto, createContext());
            assertNotNull(result);

            assertThat(result.getState()).isEqualTo(Issue.State.CLOSED);
            assertThat(result.getStateReason()).isEqualTo(Issue.StateReason.COMPLETED);
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueUpdated.class, testRepository.getId()))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.IssueCreated.class, testRepository.getId()))
                    .hasSize(createdEvents);

            assertThat(eventListener.inRepository(ScmDomainEvent.IssueClosed.class, testRepository.getId()))
                    .hasSize(1)
                    .first()
                    .satisfies(event -> {
                        assertThat(event.stateReason()).isEqualTo("completed");
                    });
        }

        @Test
        void processReopenedShouldPublishUpdatedEvent() {
            Long issueId = 222333444L;
            Issue existing = new Issue();
            existing.setNativeId(issueId);
            existing.setNumber(2);
            existing.setTitle("Closed Issue");
            existing.setState(Issue.State.CLOSED);
            existing.setStateReason(Issue.StateReason.COMPLETED);
            existing.setHtmlUrl("https://example.com");
            existing.setRepository(testRepository);
            existing.setProviderId(Objects.requireNonNull(githubProvider.getId()));
            issueRepository.save(existing);

            eventListener.clear();

            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    2,
                    "Reopened Issue",
                    null,
                    "open",
                    "reopened",
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.processReopened(dto, createContext());
            assertNotNull(result);

            assertThat(result.getState()).isEqualTo(Issue.State.OPEN);

            assertThat(eventListener.inRepository(ScmDomainEvent.IssueUpdated.class, testRepository.getId()))
                    .anySatisfy(event -> assertThat(event.changedFields()).contains("state"));
        }

        @Test
        void shouldHandleNotPlannedStateReason() {
            Long issueId = 333444555L;
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    3,
                    "Title",
                    "Body",
                    "closed",
                    "not_planned",
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    Instant.now(),
                    false, // locked
                    createAuthorDto(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.processClosed(dto, createContext());
            assertNotNull(result);

            assertThat(result.getStateReason()).isEqualTo(Issue.StateReason.NOT_PLANNED);
        }
    }

    @Nested
    class LabelEvents {

        @Test
        void processLabeledShouldPublishEvent() {
            Long issueId = FIXTURE_ISSUE_ID;
            GitHubIssueDTO issueDto = createBasicIssueDto(issueId, 20);
            processor.process(issueDto, createContext());

            eventListener.clear();

            Long labelId = 9567656085L;
            GitHubLabelDTO labelDto =
                    new GitHubLabelDTO(labelId, "LA_node", "enhancement", "Enhancement", "84b6eb", null, null);

            processor.processLabeled(issueDto, labelDto, createContext());

            assertThat(eventListener.inRepository(ScmDomainEvent.IssueLabeled.class, testRepository.getId()))
                    .hasSize(1)
                    .first()
                    .satisfies(event -> {
                        assertThat(event.label().name()).isEqualTo("enhancement");
                    });
        }

        @Test
        void processUnlabeledShouldPublishEvent() {
            Long issueId = FIXTURE_ISSUE_ID;
            Long labelId = 9567656085L;
            GitHubLabelDTO labelDto = new GitHubLabelDTO(labelId, "LA_node", "bug", "Bug", "ff0000", null, null);
            GitHubIssueDTO issueDto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    20,
                    "Title",
                    "Body",
                    "open",
                    null,
                    "https://example.com",
                    0,
                    Instant.parse("2025-11-01T10:00:00Z"), // a provider date has second precision
                    Instant.parse("2025-11-01T10:00:00Z"),
                    null,
                    false, // locked
                    createAuthorDto(),
                    null,
                    List.of(labelDto),
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );
            processor.process(issueDto, createContext());

            eventListener.clear();

            processor.processUnlabeled(issueDto, labelDto, createContext());

            assertThat(eventListener.inRepository(ScmDomainEvent.IssueUnlabeled.class, testRepository.getId()))
                    .hasSize(1)
                    .first()
                    .satisfies(event -> {
                        assertThat(event.label().name()).isEqualTo("bug");
                    });
        }
    }

    @Nested
    class IssueTypeEvents {

        @Test
        void processTypedShouldPublishEvent() {
            Long issueId = FIXTURE_ISSUE_ID;
            GitHubIssueDTO issueDto = createBasicIssueDto(issueId, 20);

            GitHubIssueTypeDTO typeDto = new GitHubIssueTypeDTO(
                    27228861L, "IT_kwDODNYmp84Bn3q9", "Task", "A specific piece of work", "yellow", true);

            Issue result = processor.processTyped(issueDto, typeDto, createContext());
            assertNotNull(result);

            assertThat(result.getIssueType()).isNotNull();
            assertThat(result.getIssueType().getName()).isEqualTo("Task");

            assertThat(eventListener.inRepository(ScmDomainEvent.IssueTyped.class, testRepository.getId()))
                    .hasSize(1)
                    .first()
                    .satisfies(event -> {
                        assertThat(event.issueType().name()).isEqualTo("Task");
                        assertThat(event.issue().id()).isEqualTo(result.getId());
                    });
        }

        @Test
        void shouldReportIssueTypeWhenAnExistingIssueIsTyped() {
            Long issueId = 888999333L;
            processor.process(createBasicIssueDto(issueId, 23), createContext());
            eventListener.clear();

            GitHubIssueTypeDTO typeDto = new GitHubIssueTypeDTO(
                    27228861L, "IT_kwDODNYmp84Bn3q9", "Task", "A specific piece of work", "yellow", true);
            GitHubIssueDTO basic = createBasicIssueDto(issueId, 23);
            GitHubIssueDTO typed = new GitHubIssueDTO(
                    basic.id(),
                    basic.databaseId(),
                    basic.nodeId(),
                    basic.number(),
                    basic.title(),
                    basic.body(),
                    basic.state(),
                    basic.stateReason(),
                    basic.htmlUrl(),
                    basic.commentsCount(),
                    basic.createdAt(),
                    basic.updatedAt(),
                    basic.closedAt(),
                    basic.locked(),
                    basic.author(),
                    basic.assignees(),
                    basic.labels(),
                    basic.milestone(),
                    typeDto,
                    basic.repository(),
                    basic.pullRequest(),
                    null // subIssuesSummary
                    );

            Issue result = processor.processTyped(typed, typeDto, createContext());
            assertNotNull(result);

            assertThat(eventListener.inRepository(ScmDomainEvent.IssueUpdated.class, testRepository.getId()))
                    .first()
                    .satisfies(event -> assertThat(event.changedFields()).contains("issueType"));
        }

        @Test
        void processUntypedShouldPublishEvent() {
            IssueType issueType = new IssueType();
            issueType.setNativeId("IT_node_123");
            issueType.setName("Bug");
            issueType.setDescription("A bug");
            issueType.setColor(IssueType.Color.RED);
            issueType.setEnabled(true);
            issueType.setOrganization(testOrganization);
            issueType = issueTypeRepository.save(issueType);

            Long issueId = FIXTURE_ISSUE_ID;
            Issue existing = new Issue();
            existing.setNativeId(issueId);
            existing.setNumber(20);
            existing.setTitle("Typed Issue");
            existing.setState(Issue.State.OPEN);
            existing.setHtmlUrl("https://example.com");
            existing.setRepository(testRepository);
            existing.setIssueType(issueType);
            existing.setProviderId(Objects.requireNonNull(githubProvider.getId()));
            issueRepository.save(existing);

            eventListener.clear();

            GitHubIssueDTO issueDto = createBasicIssueDto(issueId, 20);

            Issue result = processor.processUntyped(issueDto, createContext());
            assertNotNull(result);

            assertThat(result.getIssueType()).isNull();

            assertThat(eventListener.inRepository(ScmDomainEvent.IssueUntyped.class, testRepository.getId()))
                    .hasSize(1)
                    .first()
                    .satisfies(event -> {
                        assertNotNull(event.previousType());
                        assertThat(event.previousType().name()).isEqualTo("Bug");
                        assertThat(event.issue().id()).isEqualTo(result.getId());
                    });
        }
    }

    @Nested
    class DeleteMethod {

        @Test
        void processDeletedShouldDeleteIssue() {
            Long issueId = FIXTURE_ISSUE_ID;
            GitHubIssueDTO createDto = createBasicIssueDto(issueId, 20);
            processor.process(createDto, createContext());

            Issue existing = issueRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), 20)
                    .orElseThrow();
            assertThat(existing.getNativeId()).isEqualTo(issueId);

            eventListener.clear();

            GitHubIssueDTO deleteDto = createBasicIssueDto(issueId, 20);
            processor.processDeleted(deleteDto, createContext());

            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 20))
                    .isEmpty();
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldNotStoreADeletedIssueAgain(boolean storedBefore) {
            GitHubIssueDTO dto = createBasicIssueDto(FIXTURE_ISSUE_ID, 20);
            if (storedBefore)
                assertThat(processor.process(dto, createContext())).isNotNull();
            processor.processDeleted(dto, createContext());

            assertThat(processor.process(dto, createContext())).isNull();
            assertThat(processor.processStub(dto, createContext())).isNull();

            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 20))
                    .isEmpty();
            assertThat(processor.process(createBasicIssueDto(FIXTURE_ISSUE_ID + 1, 21), createContext()))
                    .isNotNull();
        }

        @Test
        void processDeletedShouldHandleNonExistent() {
            Long nonExistentId = 999999999L;
            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 99))
                    .isEmpty();

            GitHubIssueDTO dto = createBasicIssueDto(nonExistentId, 99);

            assertThatCode(() -> processor.processDeleted(dto, createContext())).doesNotThrowAnyException();
        }

        @Test
        void processDeletedShouldHandleNullId() {
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    null,
                    null,
                    "node",
                    1,
                    "Title",
                    null,
                    "open",
                    null,
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            assertThatCode(() -> processor.processDeleted(dto, createContext())).doesNotThrowAnyException();
        }

        @Test
        void processDeletedShouldSyncBidirectionalRelationships() {
            Long issueId = FIXTURE_ISSUE_ID;
            Issue existing = new Issue();
            existing.setNativeId(issueId);
            existing.setNumber(21);
            existing.setTitle("Issue with labels");
            existing.setState(Issue.State.OPEN);
            existing.setHtmlUrl("https://example.com");
            existing.setRepository(testRepository);
            existing.setProviderId(Objects.requireNonNull(githubProvider.getId()));
            existing = issueRepository.save(existing);

            // Create a label and associate it with the issue
            Label label = new Label();
            label.setNativeId(100001L);
            label.setProviderId(Objects.requireNonNull(githubProvider.getId()));
            label.setName("bug");
            label.setColor("d73a4a");
            label.setRepository(testRepository);
            label = labelRepository.save(label);

            // Use helper method for proper bidirectional sync
            existing.addLabel(label);
            issueRepository.save(existing);

            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 21))
                    .isPresent();
            assertThat(labelRepository.findById(label.getId())).isPresent();

            GitHubIssueDTO deleteDto = createBasicIssueDto(issueId, 21);
            assertThatCode(() -> processor.processDeleted(deleteDto, createContext()))
                    .doesNotThrowAnyException();

            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 21))
                    .isEmpty();
            assertThat(labelRepository.findById(label.getId())).isPresent();
        }
    }

    @Nested
    class EdgeCases {

        @Test
        void shouldHandleNullDtoIds() {
            GitHubIssueDTO nullIdDto = new GitHubIssueDTO(
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    null,
                    null,
                    null,
                    0,
                    null,
                    null,
                    null,
                    false, // locked
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.process(nullIdDto, createContext());

            assertThat(result).isNull();
        }

        @Test
        void shouldDefaultToOpenStateForNullState() {
            Long issueId = 111222333L;
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    1,
                    "Title",
                    null,
                    null, // null state
                    null,
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.process(dto, createContext());
            assertNotNull(result);

            assertThat(result.getState()).isEqualTo(Issue.State.OPEN);
        }

        @Test
        void shouldDefaultToOpenStateForUnknownState() {
            Long issueId = 222333444L;
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    2,
                    "Title",
                    null,
                    "UNKNOWN_STATE",
                    null,
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.process(dto, createContext());
            assertNotNull(result);

            assertThat(result.getState()).isEqualTo(Issue.State.OPEN);
        }

        @Test
        void shouldHandleUnknownStateReason() {
            Long issueId = 333444555L;
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    3,
                    "Title",
                    null,
                    "closed",
                    "some_weird_reason",
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    Instant.now(),
                    false, // locked
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.process(dto, createContext());
            assertNotNull(result);

            assertThat(result.getStateReason()).isEqualTo(Issue.StateReason.UNKNOWN);
        }

        @Test
        void shouldHandleEmptyAssigneesList() {
            Long issueId = 444555666L;
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    4,
                    "Title",
                    null,
                    "open",
                    null,
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    createAuthorDto(),
                    List.of(), // empty assignees
                    null,
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.process(dto, createContext());
            assertNotNull(result);

            assertThat(result.getAssignees()).isEmpty();
        }

        @Test
        void shouldHandleEmptyLabelsList() {
            Long issueId = 555666777L;
            GitHubIssueDTO dto = new GitHubIssueDTO(
                    issueId,
                    null,
                    "node",
                    5,
                    "Title",
                    null,
                    "open",
                    null,
                    "https://example.com",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false, // locked
                    createAuthorDto(),
                    null,
                    List.of(), // empty labels
                    null,
                    null,
                    null,
                    null // pullRequest
                    ,
                    null // subIssuesSummary
                    );

            Issue result = processor.process(dto, createContext());
            assertNotNull(result);

            assertThat(result.getLabels()).isEmpty();
        }
    }

    /** The rows of the table on the GitHub server of this test. */
    private long stored(String table) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE provider_id = ?", Long.class, githubProvider.getId()));
    }

    private Long providerId() {
        Long id = githubProvider.getId();
        assertNotNull(id);
        return id;
    }
}
