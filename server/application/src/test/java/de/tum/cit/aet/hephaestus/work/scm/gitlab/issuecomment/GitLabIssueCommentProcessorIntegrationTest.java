package de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

// Preserve updated_at independently of created_at so edits remain detectable after sync.
@DisplayName("GitLab Issue Comment Processor — sync path")
class GitLabIssueCommentProcessorIntegrationTest extends BaseIntegrationTest {

    private static final String FIXTURE_ORG_LOGIN = "hephaestustest";
    private static final String FIXTURE_REPO_FULL_NAME = "hephaestustest/demo-repository";

    private static final long NATIVE_NOTE_ID = 4_406_174L;
    private static final String CREATED_AT = "2026-01-31T18:27:14Z";
    private static final String UPDATED_AT_SAME = CREATED_AT;
    private static final String UPDATED_AT_LATER = "2026-02-01T09:10:11Z";
    private static final String UPDATED_AT_LATER_AGAIN = "2026-02-15T12:00:00Z";

    @Autowired
    private GitLabIssueCommentProcessor processor;

    @Autowired
    private IssueCommentRepository commentRepository;

    @Autowired
    private IssueRepository issueRepository;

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

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TransactionTemplate transactions;

    private IdentityProvider gitlabProvider;
    private long providerId;
    private Repository testRepository;
    private Issue testIssue;
    private Workspace testWorkspace;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        eventListener.clear();
        setupTestData();
    }

    @Test
    void shouldPersistUpdatedAtVerbatimWhenCreatingNewComment() {
        GitLabIssueCommentProcessor.SyncNoteData data = buildData("First comment", CREATED_AT, UPDATED_AT_LATER);

        IssueComment saved = processor.processFromSync(
                data, testIssue, providerId, testWorkspace.getId(), null, CommentRead.UNCONFIRMED);

        assertThat(saved).isNotNull();
        Instant expectedCreated = OffsetDateTime.parse(CREATED_AT).toInstant();
        Instant expectedUpdated = OffsetDateTime.parse(UPDATED_AT_LATER).toInstant();
        assertThat(saved.getCreatedAt()).isEqualTo(expectedCreated);
        assertThat(saved.getUpdatedAt()).isEqualTo(expectedUpdated);
        assertThat(saved.getUpdatedAt()).isNotEqualTo(saved.getCreatedAt());
    }

    @Test
    void shouldAddUpdatedAtToChangedFieldsWhenUpdatedAtDivergesOnUpsert() {
        // Insert a comment whose updatedAt initially equals createdAt.
        processor.processFromSync(
                buildData("Original body", CREATED_AT, UPDATED_AT_SAME),
                testIssue,
                providerId,
                testWorkspace.getId(),
                null,
                CommentRead.UNCONFIRMED);
        eventListener.clear();

        // Re-sync with a later updatedAt (body unchanged — tests the divergence path in isolation).
        IssueComment saved = processor.processFromSync(
                buildData("Original body", CREATED_AT, UPDATED_AT_LATER),
                testIssue,
                providerId,
                testWorkspace.getId(),
                null,
                CommentRead.UNCONFIRMED);

        assertThat(saved).isNotNull();
        assertThat(saved.getUpdatedAt())
                .isEqualTo(OffsetDateTime.parse(UPDATED_AT_LATER).toInstant());
        assertThat(saved.getCreatedAt())
                .isEqualTo(OffsetDateTime.parse(CREATED_AT).toInstant());
        assertThat(saved.getUpdatedAt()).isNotEqualTo(saved.getCreatedAt());

        List<ScmDomainEvent.CommentUpdated> updates =
                eventListener.inRepository(ScmDomainEvent.CommentUpdated.class, testRepository.getId());
        assertThat(updates).hasSize(1);
        assertThat(updates.get(0).changedFields()).contains("updatedAt");
    }

    @Test
    void shouldNotEmitUpdateEventWhenUpdatedAtUnchangedOnResync() {
        GitLabIssueCommentProcessor.SyncNoteData first = buildData("Body", CREATED_AT, UPDATED_AT_LATER);
        processor.processFromSync(first, testIssue, providerId, testWorkspace.getId(), null, CommentRead.UNCONFIRMED);
        eventListener.clear();

        // Re-sync with identical body and identical updatedAt — no-op.
        IssueComment saved = processor.processFromSync(
                buildData("Body", CREATED_AT, UPDATED_AT_LATER),
                testIssue,
                providerId,
                testWorkspace.getId(),
                null,
                CommentRead.UNCONFIRMED);

        assertThat(saved).isNotNull();
        assertThat(eventListener.inRepository(ScmDomainEvent.CommentUpdated.class, testRepository.getId()))
                .isEmpty();
        assertThat(eventListener.inRepository(ScmDomainEvent.CommentCreated.class, testRepository.getId()))
                .isEmpty();
    }

    @Test
    void shouldNotFallBackToCreatedAtWhenUpdatedAtIsNull() {
        // Seed with a real divergent updatedAt so we can prove the null branch does
        // not overwrite the stored value with createdAt.
        processor.processFromSync(
                buildData("Body", CREATED_AT, UPDATED_AT_LATER),
                testIssue,
                providerId,
                testWorkspace.getId(),
                null,
                CommentRead.UNCONFIRMED);
        eventListener.clear();

        IssueComment saved = processor.processFromSync(
                buildData("Body", CREATED_AT, null),
                testIssue,
                providerId,
                testWorkspace.getId(),
                null,
                CommentRead.UNCONFIRMED);

        assertThat(saved).isNotNull();
        // updatedAt must remain the previously persisted value — not silently
        // collapsed to createdAt when the feed omits the field.
        assertThat(saved.getUpdatedAt())
                .isEqualTo(OffsetDateTime.parse(UPDATED_AT_LATER).toInstant());
        assertThat(saved.getUpdatedAt()).isNotEqualTo(saved.getCreatedAt());
    }

    @Test
    void shouldEmitCommentCreatedWithDistinctUpdatedAtWhenFirstSyncSeesEditedNote() {
        // Fresh scheduler run, comment already edited on GitLab. The created event must
        // not lie about updatedAt — the first insert path is responsible for the initial value.
        IssueComment saved = processor.processFromSync(
                buildData("Edited before we saw it", CREATED_AT, UPDATED_AT_LATER_AGAIN),
                testIssue,
                providerId,
                testWorkspace.getId(),
                null,
                CommentRead.UNCONFIRMED);

        assertThat(saved).isNotNull();
        assertThat(saved.getUpdatedAt())
                .isEqualTo(OffsetDateTime.parse(UPDATED_AT_LATER_AGAIN).toInstant());
        assertThat(saved.getCreatedAt())
                .isEqualTo(OffsetDateTime.parse(CREATED_AT).toInstant());
        assertThat(eventListener.inRepository(ScmDomainEvent.CommentCreated.class, testRepository.getId()))
                .hasSize(1);
        // First-seen comment must not produce a spurious CommentUpdated event.
        assertThat(eventListener.inRepository(ScmDomainEvent.CommentUpdated.class, testRepository.getId()))
                .isEmpty();
    }

    @Test
    void shouldNotMoveANoteStoredUnderAnotherIssueWhenAWebhookNamesItsId() throws Exception {
        IssueComment stored = processor.processFromSync(
                buildData("Original body", CREATED_AT, UPDATED_AT_SAME),
                testIssue,
                providerId,
                testWorkspace.getId(),
                null,
                CommentRead.UNCONFIRMED);
        assertNotNull(stored);
        ObjectNode payload = (ObjectNode)
                objectMapper.readTree(new ClassPathResource("gitlab/note.issue.create.json").getContentAsByteArray());
        ((ObjectNode) payload.get("issue")).put("iid", 6).put("id", 422_297L);
        ((ObjectNode) payload.get("object_attributes"))
                .put("noteable_id", 422_297L)
                .put("note", "Rewritten body");
        var event = objectMapper.treeToValue(payload, GitLabNoteEventDTO.class);
        var context = ProcessingContext.forWebhook(
                testWorkspace.getId(), testRepository, "create", IdentityProviderType.GITLAB);

        transactions.executeWithoutResult(
                status -> assertThat(processor.resolveParent(event, context)).isNull());
        assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 6))
                .isEmpty();
        IssueComment unchanged = commentRepository.findById(stored.getId()).orElseThrow();
        Issue parentIssue = unchanged.getIssue();
        assertNotNull(parentIssue);
        assertThat(parentIssue.getId()).isEqualTo(testIssue.getId());
        assertThat(unchanged.getBody()).isEqualTo("Original body");
    }

    private GitLabIssueCommentProcessor.SyncNoteData buildData(
            String body, String createdAt, @Nullable String updatedAt) {
        return new GitLabIssueCommentProcessor.SyncNoteData(
                NATIVE_NOTE_ID,
                body,
                "https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/5#note_" + NATIVE_NOTE_ID,
                "gid://gitlab/User/90001",
                "ab12cde",
                "Muster, Max (Erika)",
                "https://gitlab.lrz.de/uploads/-/system/user/avatar/90001/avatar.png",
                "https://gitlab.lrz.de/ab12cde",
                null,
                createdAt,
                updatedAt);
    }

    private void setupTestData() {
        gitlabProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")));
        Long savedProviderId = gitlabProvider.getId();
        assertNotNull(savedProviderId);
        providerId = savedProviderId;

        Organization org = new Organization();
        org.setNativeId(1L);
        org.setLogin(FIXTURE_ORG_LOGIN);
        org.setCreatedAt(Instant.parse(CREATED_AT));
        org.setUpdatedAt(Instant.parse(CREATED_AT));
        org.setName("HephaestusTest");
        org.setAvatarUrl("");
        org.setHtmlUrl("https://gitlab.lrz.de/hephaestustest");
        org.setProviderId(Objects.requireNonNull(gitlabProvider.getId()));
        org = organizationRepository.save(org);

        Repository repo = new Repository();
        repo.setNativeId(246_765L);
        repo.setName("demo-repository");
        repo.setNameWithOwner(FIXTURE_REPO_FULL_NAME);
        repo.setHtmlUrl("https://gitlab.lrz.de/hephaestustest/demo-repository");
        repo.setVisibility(Repository.Visibility.PRIVATE);
        repo.setDefaultBranch("main");
        repo.setCreatedAt(Instant.parse(CREATED_AT));
        repo.setUpdatedAt(Instant.parse(CREATED_AT));
        repo.setPushedAt(Instant.parse(CREATED_AT));
        repo.setOrganization(org);
        repo.setProviderId(Objects.requireNonNull(gitlabProvider.getId()));
        testRepository = repositoryRepository.save(repo);

        Issue issue = new Issue();
        issue.setNativeId(422_296L);
        issue.setProviderId(Objects.requireNonNull(gitlabProvider.getId()));
        issue.setNumber(5);
        issue.setTitle("Feature: Add user authentication");
        issue.setBody("Implement OAuth2 authentication flow");
        issue.setState(Issue.State.OPEN);
        issue.setHtmlUrl("https://gitlab.lrz.de/hephaestustest/demo-repository/-/issues/5");
        issue.setCreatedAt(Instant.parse(CREATED_AT));
        issue.setUpdatedAt(Instant.parse(CREATED_AT));
        issue.setRepository(testRepository);
        testIssue = issueRepository.save(issue);

        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test-gitlab");
        workspace.setDisplayName("HephaestusTest GitLab");
        workspace.resume();
        workspace.setPublicActivityEnabled(true);
        workspace.setAccountLogin(FIXTURE_ORG_LOGIN);
        workspace.setAccountType(AccountType.ORG);
        testWorkspace = workspaceRepository.save(workspace);
        WorkspaceTestFixtures.linkOrganization(testWorkspace, org.getId());
    }
}
