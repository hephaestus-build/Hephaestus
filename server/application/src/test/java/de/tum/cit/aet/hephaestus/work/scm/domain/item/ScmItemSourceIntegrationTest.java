package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.facts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.longThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackNotSentException;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedSourceFingerprints;
import de.tum.cit.aet.hephaestus.reviews.context.ItemEvidenceCapture;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.PracticeStandingService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultCurrentness;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFreshness;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.result.UnattributedResults;
import de.tum.cit.aet.hephaestus.reviews.result.dto.PracticeStandingDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.PracticeStandingResultDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ItemEventState;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewDue;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOccasionRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOccasions;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStanding;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.api.ItemSourceObserved;
import de.tum.cit.aet.hephaestus.work.api.WorkRelationDTO.WorkRelationKind;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventRepository;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.GeneralReviewCommentContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.Commit;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmContributorQueryRepository.AddressLink;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmContributorQueryRepository.AddressOwner;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.scm.github.subissue.GitHubSubIssueSyncService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.gitlab.GitLabStoppedProjectService;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.work.spi.ItemMergeTimeQuery;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.work.spi.ReviewStateValue;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class ScmItemSourceIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData resultData;

    @Autowired
    private ResultRepository results;

    @Autowired
    private LabelRepository labels;

    @Autowired
    private ItemRepository itemRows;

    @Autowired
    private PracticeVersionService practiceVersions;

    @MockitoSpyBean
    private ResultCurrentness currentness;

    @Autowired
    private ReviewOccasionRepository reviewOccasions;

    @Autowired
    private ReviewDue driver;

    @Autowired
    private ScmItemService sources;

    @Autowired
    private ScmItemSourceQuery sourceQuery;

    @Autowired
    private ItemEvidenceCapture contexts;

    @Autowired
    private ScmSourceFingerprints fingerprints;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private ResultFreshness freshness;

    @Autowired
    private ItemIndexService writer;

    @Autowired
    private ItemDescriptorRegistry descriptors;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private PullRequestRepository pulls;

    @Autowired
    private PullRequestReviewRepository reviews;

    @Autowired
    private UserRepository users;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ItemEventRepository events;

    @Autowired
    private ReviewOccasions decisions;

    @Autowired
    private MonitoredRepositoryQuery monitored;

    @Autowired
    private ScmItemSourceAccess sourceAccess;

    @MockitoSpyBean
    private ScmItemAccess itemAccess;

    @Autowired
    private ProductItemQuery productItems;

    @Autowired
    private ItemMergeTimeQuery mergeTimes;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private CommitContributorRepository contributors;

    @Autowired
    private ScmContributorQueryRepository contributorQueries;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepositoryMonitorService monitorService;

    @Autowired
    private GitLabStoppedProjectService stoppedProjects;

    @Autowired
    private FeedbackRepository feedbackRows;

    @Autowired
    private FeedbackTargetResolver targets;

    @Autowired
    private JobEvidenceFiles evidenceFiles;

    @Autowired
    private EvidenceFolderPersonDataCatalog evidenceCopies;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private PracticeModelTestFixtures practiceModel;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private UnattributedResults unattributed;

    /** A work item indexed without its repository cannot be authorized through one: it is not visible. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRefuseAWorkItemWithoutAParentInsteadOfFailing(IdentityProviderType type) {
        var fixture = fixture(type);
        long workspaceId = fixture.workspace().getId();
        // Only legacy or hand-written rows lack a parent. The check stops at the missing parent, before it reads the
        // work, so the source id names no pull request.
        var orphan = writer.upsert(new ItemRegistration(
                workspaceId, ScmItemEvents.PULL_REQUEST, fixture.repository().getId(), null, null));
        assertThat(orphan.parentId()).isNull();

        for (var audience : SourceReadAudience.values())
            assertThat(sourceAccess.permits(orphan, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW, audience))
                    .as(audience.name())
                    .isFalse();
        // A capture of it stops with a capture code, never a crash. With no pull request behind it, that code is
        // ITEM_REMOVED: the work is checked before its parent.
        assertThatThrownBy(() -> sources.pin(orphan, null)).isInstanceOf(ItemCaptureException.class);
    }

    @Autowired
    private ScmItemReferences references;

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldReadOnlyConfirmedReferencesWithTheSameStatementCountForOneOrManyFiles(IdentityProviderType type) {
        var fixture = fixture(type);
        long workspace = fixture.workspace().getId();
        var repository = fixture.repository();
        var root = importRepository(workspace, repository.getId());
        var files = new ArrayList<ItemRef>();
        for (int i = 0; i < 20; i++)
            files.add(writer.upsert(
                    new ItemRegistration(workspace, ScmItemEvents.FILE, null, root.itemId(), "src/" + i + ".java")));
        assertThat(references.references(workspace, 73L, files)).isEmpty();
        confirmPublic(workspace);
        var small = reads.measure(() -> references.references(workspace, 73L, List.of(files.getFirst())));
        var large = reads.measure(() -> references.references(workspace, 73L, files));
        assertThat(large.value()).hasSize(files.size());
        var first = (ProviderReference.Visible)
                Objects.requireNonNull(large.value().get(files.getFirst().itemId()));
        assertThat(first.path()).isEqualTo("src/0.java");
        assertThat(((ProviderReference.VisiblePlace) Objects.requireNonNull(first.place())).path())
                .isEqualTo(repository.getNameWithOwner());
        assertThat(large.cost().statements()).isEqualTo(small.cost().statements());
        jdbc.update("UPDATE repository_to_monitor SET unavailable_since=now() WHERE workspace_id=?", workspace);
        assertThat(references.references(workspace, 73L, files)).isEmpty();
    }

    @Autowired
    private ScmLinkedWork linked;

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRequireBothImportsForTheClosingLinkAndTheActivityFlag(IdentityProviderType type) {
        var fixture = fixture(type);
        var pull = recordedPullRequest(fixture);
        long workspace = pull.workspaceId();
        long pullId = Objects.requireNonNull(pull.sourceId());
        var issue = progressIssue(fixture, 74, null);
        long issueId = Objects.requireNonNull(issue.getId());
        var target =
                writer.upsert(new ItemRegistration(workspace, ScmItemEvents.ISSUE, issueId, pull.parentId(), null));
        confirmPublic(workspace);
        var names = references.references(workspace, 73L, List.of(pull, target));
        var change = (ProviderReference.Visible) Objects.requireNonNull(names.get(pull.itemId()));
        var task = (ProviderReference.Visible) Objects.requireNonNull(names.get(target.itemId()));
        Map<Long, ProviderReference> requested = Map.of(pullId, change, issueId, task);
        assertThat(linked.resolve(workspace, 73L, requested))
                .containsEntry(pullId, new ScmLinkedWork.Resolved(pull.itemId(), false));
        jdbc.update("INSERT INTO pull_request_closing_issue (pull_request_id, issue_id) VALUES (?,?)", pullId, issueId);
        var both = linked.resolve(workspace, 73L, requested);
        assertThat(both)
                .containsEntry(pullId, new ScmLinkedWork.Resolved(pull.itemId(), true))
                .containsEntry(issueId, new ScmLinkedWork.Resolved(target.itemId(), true));
        var edges = linked.related(pull, 73L, change, "e".repeat(40), 10);
        assertThat(edges).singleElement().satisfies(edge -> {
            assertThat(edge.kind()).isEqualTo(WorkRelationKind.CLOSES);
            assertThat(edge.item().id()).isEqualTo(Long.toString(target.itemId()));
        });
        assertThat(linked.related(target, 73L, task, null, 10))
                .singleElement()
                .satisfies(edge -> assertThat(edge.kind()).isEqualTo(WorkRelationKind.CLOSED_BY));
        assertThat(linked.related(pull, 73L, change, "d".repeat(40), 10)).isEmpty();
        assertThat(writer.remove(workspace, target.itemId(), Instant.now())).isTrue();
        assertThat(linked.related(pull, 73L, change, "e".repeat(40), 10)).isEmpty();
        assertThat(linked.resolve(workspace, 73L, requested))
                .containsExactlyEntriesOf(Map.of(pullId, new ScmLinkedWork.Resolved(pull.itemId(), false)));
    }

    @Test
    void shouldWithholdAConfidentialIssueInsteadOfReportingItsRemoval() {
        var fixture = fixture(IdentityProviderType.GITLAB);
        long workspace = fixture.workspace().getId();
        var issue = progressIssue(fixture, 130, null);
        var root = importRepository(workspace, fixture.repository().getId());
        var item =
                writer.upsert(new ItemRegistration(workspace, ScmItemEvents.ISSUE, issue.getId(), root.itemId(), null));
        confirmPublic(workspace);
        assertThat(references.references(workspace, 73L, List.of(item))).containsKey(item.itemId());
        assertThat(issues.tombstoneConfidentialIssue(
                        fixture.repository().getId(),
                        issue.getNumber(),
                        issue.getProviderId(),
                        issue.getNativeId(),
                        null,
                        Instant.now()))
                .isOne();
        assertThat(references.references(workspace, 73L, List.of(item))).isEmpty();
    }

    private ItemRef importRepository(long workspace, long repository) {
        return writer.importRoot(
                new ItemRegistration(workspace, ScmItemEvents.REPOSITORY, repository, null, null),
                WorkspaceTestFixtures.sourceId(workspace));
    }

    @Test
    void shouldKeepTheSameRepositoryOnTwoGitLabAccountsSeparateWhenOneLosesAccess() {
        var fixture = fixture(IdentityProviderType.GITLAB, "/nested/source");
        var workspace = fixture.workspace();
        long workspaceId = workspace.getId();
        var repository = fixture.repository();
        long first = WorkspaceTestFixtures.sourceId(workspaceId);
        var nested = new Connection(
                workspaceId,
                IntegrationKind.GITLAB,
                new GitLabConfig(fixture.provider().getServerUrl(), 43L, null));
        ConnectionFixtures.confirmRoot(
                nested, new Connection.Root(43L, AccountType.ORG, workspace.getAccountLogin() + "/nested", null));
        ConnectionFixtures.reachState(nested, ConnectionState.ACTIVE);
        long second = connections.saveAndFlush(nested).getId();
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, second, repository.getNameWithOwner(), repository.getNativeId()));
        var registration = new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, repository.getId(), null, null);
        var parentImport = writer.importRoot(registration, first);
        var nestedImport = writer.importRoot(registration, second);
        var imports = List.of(parentImport, nestedImport);
        confirmPublic(workspaceId);

        var names = references.references(workspaceId, 73L, imports);
        assertThat(names).containsOnlyKeys(parentImport.itemId(), nestedImport.itemId());
        for (var item : imports) {
            var name = (ProviderReference.Visible) Objects.requireNonNull(names.get(item.itemId()));
            assertThat(name.origin().sourceKey()).isEqualTo(String.valueOf(item.connectionId()));
        }
        assertThat(monitored.repositories(workspaceId)).containsOnlyKeys(parentImport.itemId(), nestedImport.itemId());
        assertThat(sources.labels(workspaceId, imports)).containsOnlyKeys(parentImport.itemId(), nestedImport.itemId());

        jdbc.update(
                "UPDATE repository_to_monitor SET unavailable_since=now() WHERE workspace_id=? AND connection_id=?",
                workspaceId,
                first);
        assertThat(references.references(workspaceId, 73L, imports)).containsOnlyKeys(nestedImport.itemId());
    }

    @Test
    void shouldRefuseUnboundAndReplacedRootsEvenWhenTheCurrentConnectionListsTheSameRepository() {
        var fixture = fixture(IdentityProviderType.GITLAB);
        var workspace = fixture.workspace();
        long id = workspace.getId();
        var registration = new ItemRegistration(
                id, ScmItemEvents.REPOSITORY, fixture.repository().getId(), null, null);
        var unbound = writer.upsert(registration);
        var previous = writer.importRoot(registration, WorkspaceTestFixtures.sourceId(id));
        confirmPublic(id);
        assertThat(references.references(id, 73L, List.of(unbound, previous))).containsOnlyKeys(previous.itemId());

        var ended = connections.findActive(id, IntegrationKind.GITLAB).orElseThrow();
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(ended);
        WorkspaceTestFixtures.connectGitLab(
                connections, workspace, fixture.provider().getServerUrl());
        long replacement = WorkspaceTestFixtures.sourceId(id);
        jdbc.update("""
            UPDATE repository_to_monitor SET connection_id=?, proof_connection_id=NULL,
                proof_access_generation=NULL, public_observation_at=NULL, repository_visibility_confirmed_at=NULL
            WHERE workspace_id=?
            """, replacement, id);
        confirmPublic(id);
        var current = writer.importRoot(registration, replacement);
        assertThat(references.references(id, 73L, List.of(unbound, previous, current)))
                .containsOnlyKeys(current.itemId());
        assertThat(sourceAccess.permits(previous, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
    }

    private void confirmPublic(long workspace) {
        jdbc.update(
                "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=now(),"
                        + " public_observation_at=now(), "
                        + WorkspaceTestFixtures.WITH_CURRENT_ACCESS + " WHERE workspace_id=?",
                workspace);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldResolveOnlyTheExactMonitoredNativeRepositoryAndAuthorizeWithoutGit(IdentityProviderType type) {
        var fixture = fixture(type);
        long workspaceId = fixture.workspace().getId();
        var root = importRepository(workspaceId, fixture.repository().getId());
        var monitor = monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspaceId,
                        WorkspaceTestFixtures.sourceId(workspaceId),
                        fixture.repository().getNameWithOwner())
                .orElseThrow();
        var reference =
                Objects.requireNonNull(monitored.repositories(workspaceId).get(root.itemId()));
        assertThat(reference.repositoryItemId()).isEqualTo(root.itemId());
        assertThat(reference.monitorId()).isEqualTo(monitor.getId());
        assertThat(reference.nameWithOwner()).isEqualTo(fixture.repository().getNameWithOwner());
        var file =
                writer.upsert(new ItemRegistration(workspaceId, ScmItemEvents.FILE, null, root.itemId(), "src/a.ts"));
        assertThat(sourceAccess.permits(file, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isTrue();
        var foreign = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(
                "foreign-access-" + UUID.randomUUID().toString().substring(0, 12)));
        assertThat(monitored.repositories(foreign.getId())).isEmpty();
        assertThat(sourceAccess.permits(
                        new ItemRef(foreign.getId(), file.itemId(), file.kind(), null, root.itemId(), file.path()),
                        SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        var otherProvider = providers.saveAndFlush(
                new IdentityProvider(type, "https://other-" + UUID.randomUUID() + ".example.test"));
        var other = new Repository();
        other.setProviderId(Objects.requireNonNull(otherProvider.getId()));
        other.setNativeId(fixture.repository().getNativeId());
        other.setName("source");
        other.setNameWithOwner(fixture.repository().getNameWithOwner());
        other.setDefaultBranch("main");
        other.setVisibility(Repository.Visibility.PUBLIC);
        other.setCreatedAt(Instant.now());
        other.setUpdatedAt(Instant.now());
        other.setPushedAt(Instant.now());
        other = repositories.saveAndFlush(other);
        var otherItem = writer.importRoot(
                new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, other.getId(), null, null),
                WorkspaceTestFixtures.sourceId(workspaceId));
        assertThat(monitored.repositories(workspaceId)).containsOnlyKeys(root.itemId());
        assertThat(sourceAccess.permits(otherItem, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        monitor.setNativeId(fixture.repository().getNativeId() == 13L ? 14L : 13L);
        monitors.saveAndFlush(monitor);
        assertThat(monitored.repositories(workspaceId)).isEmpty();
        assertThat(sourceAccess.permits(file, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        monitor.setNativeId(fixture.repository().getNativeId());
        monitors.saveAndFlush(monitor);
        writer.remove(workspaceId, root.itemId(), Instant.now());
        assertThat(monitored.repositories(workspaceId)).isEmpty();
        assertThat(sourceAccess.permits(file, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        writer.restore(workspaceId, root.itemId());
        assertThat(monitored.repositories(workspaceId)).containsOnlyKeys(root.itemId());
        assertThat(sourceAccess.permits(file, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isTrue();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepKindsParentsAndProviderIdentitiesDistinct(IdentityProviderType type) throws Exception {
        var fixture = fixture(type);
        var issue = new Issue();
        issue.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        issue.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        issue.setRepository(fixture.repository());
        issue.setNumber(7);
        issue.setTitle("An issue");
        issue.setBody("Issue body");
        issue.setState(Issue.State.OPEN);
        issue.setAuthor(fixture.author());
        issue.setHtmlUrl(fixture.repository().getHtmlUrl() + "/issues/7");
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        issue.setCommentsCount(2);
        issue = issues.saveAndFlush(issue);
        jdbc.update(
                """
                INSERT INTO issue_comment(native_id,provider_id,issue_id,body,html_url,author_association,created_at,author_id)
                VALUES (?,?,?,'second','https://example.test/comment/second','MEMBER',?,?),
                       (?,?,?,'first','https://example.test/comment/first','MEMBER',?,?)
                """,
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                fixture.provider().getId(),
                issue.getId(),
                Timestamp.from(Instant.parse("2026-10-02T10:00:00Z")),
                fixture.author().getId(),
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                fixture.provider().getId(),
                issue.getId(),
                Timestamp.from(Instant.parse("2026-10-01T10:00:00Z")),
                fixture.author().getId());
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        pull.setRepository(fixture.repository());
        pull.setNumber(7);
        pull.setTitle("A pull request");
        pull.setBody("Description");
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(fixture.author());
        pull.setHtmlUrl(fixture.repository().getHtmlUrl() + "/pull/7");
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now());
        pull.setHeadRefOid("a".repeat(40));
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        var secondAssignee = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "assignee-" + UUID.randomUUID(),
                fixture.provider()));
        pull.getAssignees().add(fixture.author());
        pull.getAssignees().add(secondAssignee);
        pull.replaceClosingIssues(Set.of(issue));
        pull = pulls.saveAndFlush(pull);
        ItemRef holder = importRepository(
                fixture.workspace().getId(), fixture.repository().getId());
        ItemRef issueRef = writer.upsert(
                new ItemRegistration(holder.workspaceId(), ScmItemEvents.ISSUE, issue.getId(), holder.itemId(), null));
        ItemRef pullRef = writer.upsert(new ItemRegistration(
                holder.workspaceId(), ScmItemEvents.PULL_REQUEST, pull.getId(), holder.itemId(), null));
        var issueSnapshot = sources.pin(issueRef, null);
        var pullSnapshot = sources.pin(pullRef, null);
        // The stored-work version is the pinned one, with the issue's discussion and the closing-issue context.
        assertThat(sources.currentVersion(issueRef)).contains(issueSnapshot.version());
        assertThat(sources.currentVersion(pullRef)).contains(pullSnapshot.version());
        assertThat(issueSnapshot.label().noun()).isEqualTo("issue");
        assertThat(issueSnapshot.label().label()).isEqualTo("#7");
        assertThat(pullSnapshot.label().label()).isEqualTo(type == IdentityProviderType.GITLAB ? "!7" : "#7");
        assertThat(issueSnapshot.state()).doesNotContainKey("baseBranch");
        assertThat(pullSnapshot.state()).containsEntry("baseBranch", "main");
        // Practices match reviewOn.state against these keys, so every declared dimension carries a declared value.
        assertThat(pullSnapshot.state()).containsEntry("state", "OPEN").containsEntry("draftStatus", "NOT_DRAFT");
        assertPublishesDeclaredState(issueSnapshot);
        assertPublishesDeclaredState(pullSnapshot);
        assertPublishesDeclaredState(sources.pin(pullRef, null));
        assertThat(pullSnapshot.label().noun())
                .isEqualTo(type == IdentityProviderType.GITLAB ? "merge request" : "pull request");
        assertThat(pullSnapshot.roles()).anySatisfy(role -> {
            assertThat(role.role()).isEqualTo(AboutRole.AUTHOR);
            assertThat(role.identity().providerId())
                    .isEqualTo(fixture.provider().getId());
            assertThat(role.identity().subject())
                    .isEqualTo(Long.toString(fixture.author().getNativeId()));
        });
        assertThat(pullSnapshot.roles().stream()
                        .filter(role -> role.role() == AboutRole.ASSIGNEE)
                        .map(role -> role.identity().subject())
                        .toList())
                .containsExactlyInAnyOrder(
                        Long.toString(fixture.author().getNativeId()), Long.toString(secondAssignee.getNativeId()));
        var named = sources.labels(holder.workspaceId(), List.of(issueRef, pullRef));
        assertThat(named.get(issueRef.itemId())).isEqualTo(issueSnapshot.label());
        assertThat(named.get(pullRef.itemId())).isEqualTo(pullSnapshot.label());
        var expectedBodies = Map.of(issueRef.itemId(), "Issue body", pullRef.itemId(), "Description");
        for (var snapshot : List.of(issueSnapshot, pullSnapshot)) {
            var core = snapshot.item().kind().equals(ScmItemEvents.ISSUE)
                    ? IssueContentSource.CORE
                    : PullRequestContentSource.CORE;
            var selected = snapshot.item().kind().equals(ScmItemEvents.ISSUE)
                    ? Set.of(core, IssueContentSource.COMMENTS)
                    : Set.of(core);
            var captured = sources.capture(
                    snapshot, new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, selected, "3.4.0", 3));
            if (snapshot.item().kind().equals(ScmItemEvents.ISSUE)) {
                var discussion = new JsonMapper().readTree(captured.files().get("context/comments.json"));
                assertThat(discussion).hasSize(2);
                assertThat(discussion.get(0).path("body").asString()).isEqualTo("first");
                assertThat(discussion.get(1).path("body").asString()).isEqualTo("second");
            }
            assertThat(captured.files()).containsKey("context/metadata.json");
            var staged = sources.record(snapshot, captured.files());
            assertThat(staged.path("title").asString())
                    .isEqualTo(snapshot.label().title());
            assertThat(staged.path("body").asString())
                    .isEqualTo(expectedBodies.get(snapshot.item().itemId()));
            assertThat(staged.path("author").asString())
                    .isEqualTo(fixture.author().getLogin());
            assertThat(staged.path("provider_id").asLong())
                    .isEqualTo(fixture.provider().getId());
            assertThat(staged.path("repository_id").asLong())
                    .isEqualTo(fixture.repository().getId());
            assertThat(captured.citableTexts())
                    .isNotEmpty()
                    .allSatisfy(text -> assertThat(text.sha256())
                            .isEqualTo(ScmVersion.contentHash(
                                    Objects.requireNonNull(captured.files().get(text.stagedPath())))));
        }
        var linked = sources.capture(
                pullSnapshot,
                new CaptureRequest(
                        UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(LinkedWorkItemContentSource.KIND), "3.4.0", 3));
        var linkedWords = Objects.requireNonNull(linked.files().get("context/linked_work_items/7.md"));
        assertThat(new String(linkedWords, StandardCharsets.UTF_8)).contains("An issue", "Issue body");
        assertThat(linked.citableTexts())
                .filteredOn(text -> text.path().equals("context/linked_work_items/7.md"))
                .singleElement()
                .satisfies(text -> {
                    assertThat(text.source()).isEqualTo(LinkedWorkItemContentSource.KIND.value());
                    assertThat(linked.files().get(text.stagedPath())).isEqualTo(linkedWords);
                    assertThat(text.sha256()).isEqualTo(ScmVersion.contentHash(linkedWords));
                });
        var wrongKind = writer.upsert(
                new ItemRegistration(holder.workspaceId(), ScmItemEvents.ISSUE, pull.getId(), holder.itemId(), null));
        assertThatThrownBy(() -> sources.pin(wrongKind, null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class, e -> assertThat(e.code()).isEqualTo(ItemCaptureCode.ITEM_REMOVED));
        var review = new PullRequestReview();
        review.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        review.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        review.setPullRequest(pull);
        review.setAuthor(fixture.author());
        review.setBody("Review words");
        review.setState(PullRequestReview.State.COMMENTED);
        review.setHtmlUrl(pull.getHtmlUrl() + "#review");
        review.setCommitId("a".repeat(40));
        review.setSubmittedAt(Instant.now());
        review = reviews.saveAndFlush(review);
        var reviewRef = writer.upsert(new ItemRegistration(
                holder.workspaceId(), ScmItemEvents.PULL_REQUEST_REVIEW, review.getId(), pullRef.itemId(), null));
        var reviewSnapshot = sources.pin(reviewRef, null);
        assertThat(reviewSnapshot.roles()).extracting(RoleHolder::role).containsExactly(AboutRole.REVIEWER);
        var second = connectedWorkspace(type, fixture.provider().getServerUrl(), "second-" + UUID.randomUUID());
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                second,
                fixture.repository().getNameWithOwner(),
                fixture.repository().getNativeId()));
        var context = new EventContext(
                UUID.randomUUID(),
                Instant.now().truncatedTo(ChronoUnit.MICROS),
                fixture.workspace().getId(),
                null,
                DataSource.WEBHOOK,
                "submitted",
                UUID.randomUUID().toString(),
                type,
                fixture.author().getId());
        var submitted = new ScmDomainEvent.ReviewSubmitted(
                ScmEventPayload.ReviewData.from(review).orElseThrow(), context);
        transactions.executeWithoutResult(status -> publisher.publishEvent(submitted));
        transactions.executeWithoutResult(status -> publisher.publishEvent(submitted));
        for (long workspaceId : List.of(holder.workspaceId(), second.getId())) {
            var repositoryItem =
                    importRepository(workspaceId, fixture.repository().getId());
            var parent = writer.upsert(new ItemRegistration(
                    workspaceId, ScmItemEvents.PULL_REQUEST, pull.getId(), repositoryItem.itemId(), null));
            var child = writer.upsert(new ItemRegistration(
                    workspaceId, ScmItemEvents.PULL_REQUEST_REVIEW, review.getId(), parent.itemId(), null));
            var event = events.findByWorkspaceIdAndItemIdAndNameAndItemVersion(
                            workspaceId,
                            child.itemId(),
                            ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED.value(),
                            sources.pin(child, null).version().value())
                    .orElseThrow();
            assertThat(event.getActorUserId()).isEqualTo(fixture.author().getId());
            assertThat(event.getRequestedById()).isNull();
            assertThat(event.getOccurredAt()).isEqualTo(context.occurredAt());
        }
        var otherFixture = fixture(type);
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                otherFixture.workspace(),
                fixture.repository().getNameWithOwner(),
                fixture.repository().getNativeId()));
        var otherRoot = importRepository(
                otherFixture.workspace().getId(), otherFixture.repository().getId());
        var wrongIssueParent = writer.upsert(new ItemRegistration(
                otherRoot.workspaceId(), ScmItemEvents.ISSUE, issue.getId(), otherRoot.itemId(), null));
        var wrongPullParent = writer.upsert(new ItemRegistration(
                otherRoot.workspaceId(), ScmItemEvents.PULL_REQUEST, pull.getId(), otherRoot.itemId(), null));
        var wrongReviewAncestor = writer.upsert(new ItemRegistration(
                otherRoot.workspaceId(),
                ScmItemEvents.PULL_REQUEST_REVIEW,
                review.getId(),
                wrongPullParent.itemId(),
                null));
        assertThat(sources.labels(
                        otherRoot.workspaceId(), List.of(wrongIssueParent, wrongPullParent, wrongReviewAncestor)))
                .isEmpty();
        for (var misparented : List.of(wrongIssueParent, wrongPullParent, wrongReviewAncestor)) {
            assertThatThrownBy(() -> sources.pin(misparented, null))
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
            assertThat(sourceAccess.permits(misparented, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                    .isFalse();
        }
        assertThat(reviewSnapshot.state()).containsEntry("baseBranch", "main");
        // A past committer who is no subject of this pull request does not stop its tree capture, whether they chose
        // No AI or were erased.
        var refusing = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "history-" + UUID.randomUUID(),
                fixture.provider()));
        var refusingIdentity = new Identity();
        refusingIdentity.setAccount(resultData.member(holder.workspaceId()));
        refusingIdentity.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        refusingIdentity.setProviderUserKey(String.valueOf(refusing.getNativeId()));
        identityRows.saveAndFlush(refusingIdentity);
        jdbc.update(
                "UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?",
                refusingIdentity.getAccount().getId());
        var erased = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "erased-" + UUID.randomUUID(),
                fixture.provider()));
        var historicalCommits = new ArrayList<Commit>();
        for (var past : List.of(refusing, erased)) {
            var historicalCommit = new Commit();
            historicalCommit.setSha((Objects.equals(past.getId(), refusing.getId()) ? "e" : "d").repeat(40));
            historicalCommit.setMessage("Earlier repository work");
            historicalCommit.setAuthoredAt(Instant.now());
            historicalCommit.setCommittedAt(Instant.now());
            historicalCommit.setRepository(fixture.repository());
            historicalCommit.setAuthor(past);
            historicalCommits.add(commits.saveAndFlush(historicalCommit));
        }
        var treeRequest = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(RepositoryTreeContentSource.KIND), "3.4.0", 3);
        assertThatCode(() -> sources.capture(pullSnapshot, treeRequest)).doesNotThrowAnyException();
        // The control: the same person's commit on the pull request makes them a subject, and the capture refuses.
        Long refusingCommit = historicalCommits.getFirst().getId();
        jdbc.update(
                "INSERT INTO commit_pull_request(commit_id,pull_request_id) VALUES (?,?)",
                refusingCommit,
                pull.getId());
        try {
            assertThatThrownBy(() -> sources.capture(pullSnapshot, treeRequest))
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
        } finally {
            jdbc.update("DELETE FROM commit_pull_request WHERE commit_id=?", refusingCommit);
        }
        UUID restriction = databaseTestUtils.erase(
                Objects.requireNonNull(fixture.provider().getId()), Long.toString(erased.getNativeId()), "");
        try {
            assertThatCode(() -> sources.capture(pullSnapshot, treeRequest)).doesNotThrowAnyException();
        } finally {
            jdbc.update("DELETE FROM identity_restriction WHERE id=?", restriction);
        }
        assertThat(mergeTimes.mergedAt(holder.workspaceId(), List.of(issueRef, pullRef, reviewRef)))
                .isEmpty();
        Instant mergedAt = Instant.parse("2026-10-14T10:00:00Z");
        pull.setMerged(true);
        pull.setMergedAt(mergedAt);
        pulls.saveAndFlush(pull);
        assertThat(mergeTimes.mergedAt(holder.workspaceId(), List.of(issueRef, pullRef, reviewRef)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(pullRef.itemId(), mergedAt, reviewRef.itemId(), mergedAt));
        assertThatThrownBy(() -> mergeTimes.mergedAt(holder.workspaceId() + 1, List.of(pullRef)))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
        pull.setMergedAt(null);
        pulls.saveAndFlush(pull);
        assertThat(mergeTimes.mergedAt(holder.workspaceId(), List.of(pullRef, reviewRef)))
                .isEmpty();
        pull.setMergedAt(mergedAt);
        pulls.saveAndFlush(pull);
        var timingMonitor = monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        holder.workspaceId(),
                        WorkspaceTestFixtures.sourceId(holder.workspaceId()),
                        fixture.repository().getNameWithOwner())
                .orElseThrow();
        timingMonitor.setNativeId(fixture.repository().getNativeId() == 13L ? 14L : 13L);
        monitors.saveAndFlush(timingMonitor);
        assertThatThrownBy(() -> mergeTimes.mergedAt(holder.workspaceId(), List.of(pullRef)))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
        timingMonitor.setNativeId(fixture.repository().getNativeId());
        monitors.saveAndFlush(timingMonitor);
        writer.remove(holder.workspaceId(), pullRef.itemId(), Instant.now());
        assertThat(mergeTimes.mergedAt(holder.workspaceId(), List.of(pullRef, reviewRef)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(pullRef.itemId(), mergedAt, reviewRef.itemId(), mergedAt));
        writer.restore(holder.workspaceId(), pullRef.itemId());
        var missingTiming = writer.upsert(new ItemRegistration(
                holder.workspaceId(), ScmItemEvents.PULL_REQUEST, Long.MAX_VALUE - 1, holder.itemId(), null));
        assertThat(mergeTimes.mergedAt(holder.workspaceId(), List.of(missingTiming, pullRef)))
                .as("work without merge facts keeps an unknown merge time, and the other work keeps its own")
                .containsExactlyEntriesOf(Map.of(pullRef.itemId(), mergedAt));

        var changed = pulls.findById(pull.getId()).orElseThrow();
        changed.setBaseRefOid("c".repeat(40));
        pulls.saveAndFlush(changed);
        assertThat(sources.pin(pullRef, null).version()).isNotEqualTo(pullSnapshot.version());
        assertThatThrownBy(() -> sources.pin(pullRef, pullSnapshot.version()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        e -> assertThat(e.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
        var foreign = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("foreign-" + UUID.randomUUID()));
        var spoof = new ItemRef(
                foreign.getId(), issueRef.itemId(), issueRef.kind(), issueRef.sourceId(), issueRef.parentId(), null);
        assertUnavailable(spoof, ItemCaptureCode.ITEM_NOT_VISIBLE);
        writer.remove(holder.workspaceId(), issueRef.itemId(), Instant.now());
        var removedLabel = Objects.requireNonNull(
                sources.labels(holder.workspaceId(), List.of(issueRef)).get(issueRef.itemId()));
        assertThat(removedLabel.title()).isEqualTo("An issue");
        assertThat(removedLabel.url()).isNull();
        // The index removal does not prove a deletion: a withdrawn repository's work leaves the index too.
        assertUnavailable(issueRef, ItemCaptureCode.ITEM_NOT_VISIBLE);
        writer.restore(holder.workspaceId(), issueRef.itemId());
        assertThat(sources.pin(issueRef, null).item()).isEqualTo(issueRef);

        // It follows the pinned version through a base change, a closing-issue edit and a description-only edit.
        var rebased = sources.pin(pullRef, null).version();
        assertThat(sources.currentVersion(pullRef)).contains(rebased);
        jdbc.update("UPDATE issue SET body=? WHERE id=?", "A changed issue body", issue.getId());
        var relinked = sources.pin(pullRef, null).version();
        assertThat(relinked).isNotEqualTo(rebased);
        assertThat(sources.currentVersion(pullRef)).contains(relinked);
        assertThat(sources.currentVersion(issueRef))
                .contains(sources.pin(issueRef, null).version());
        jdbc.update("UPDATE issue SET body=? WHERE id=?", "A changed description", pull.getId());
        var described = sources.pin(pullRef, null).version();
        assertThat(described).isNotEqualTo(relinked);
        assertThat(sources.currentVersion(pullRef)).contains(described);
        assertThat(sources.currentVersion(reviewRef)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldLeaveTheStoredVersionUnknownWhileTheWorkHasNoTitle(IdentityProviderType type) {
        var fixture = fixture(type);
        var issue = new Issue();
        issue.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        issue.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        issue.setRepository(fixture.repository());
        issue.setNumber(8);
        issue.setTitle("A titled issue");
        issue.setBody("Issue body");
        issue.setState(Issue.State.OPEN);
        issue.setAuthor(fixture.author());
        issue.setHtmlUrl(fixture.repository().getHtmlUrl() + "/issues/8");
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        long issueId = issues.saveAndFlush(issue).getId();
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        pull.setRepository(fixture.repository());
        pull.setNumber(9);
        pull.setTitle("A titled pull request");
        pull.setBody("Description");
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(fixture.author());
        pull.setHtmlUrl(fixture.repository().getHtmlUrl() + "/pull/9");
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now());
        pull.setHeadRefOid("a".repeat(40));
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        long pullId = pulls.saveAndFlush(pull).getId();
        ItemRef holder = importRepository(
                fixture.workspace().getId(), fixture.repository().getId());
        var titledWork = Map.of(
                writer.upsert(new ItemRegistration(
                        holder.workspaceId(), ScmItemEvents.ISSUE, issueId, holder.itemId(), null)),
                "A titled issue",
                writer.upsert(new ItemRegistration(
                        holder.workspaceId(), ScmItemEvents.PULL_REQUEST, pullId, holder.itemId(), null)),
                "A titled pull request");
        for (var work : titledWork.entrySet()) {
            ItemRef ref = work.getKey();
            long source = Objects.requireNonNull(ref.sourceId());
            var titled = new ProductItemQuery.CurrentWorkVersion.Known(
                    sources.pin(ref, null).version().value());
            assertThat(productItems.currentWorkVersion(ref.workspaceId(), ref.itemId()))
                    .isEqualTo(titled);
            for (String missing : List.of("NULL", "'   '")) {
                jdbc.update("UPDATE issue SET title=" + missing + " WHERE id=?", source);
                assertThatThrownBy(() -> sources.currentVersion(ref))
                        .isInstanceOfSatisfying(
                                ItemCaptureException.class,
                                failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
                assertThat(productItems.currentWorkVersion(ref.workspaceId(), ref.itemId()))
                        .isEqualTo(ProductItemQuery.CurrentWorkVersion.Unknown.INSTANCE);
            }
            jdbc.update("UPDATE issue SET title=? WHERE id=?", work.getValue(), source);
            assertThat(productItems.currentWorkVersion(ref.workspaceId(), ref.itemId()))
                    .isEqualTo(titled);
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepTheItemAndWithholdTheOccasionUntilItsProviderVersionCanBeProved(IdentityProviderType type) {
        var fixture = fixture(type);
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        pull.setRepository(fixture.repository());
        pull.setNumber(7);
        pull.setTitle("A pull request");
        pull.setBody("Description");
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(fixture.author());
        pull.setHtmlUrl(fixture.repository().getHtmlUrl() + "/pull/7");
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now());
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        pull = pulls.saveAndFlush(pull);
        var context = EventContext.forSync(fixture.workspace().getId(), null, type, Instant.now());
        long pullId = pull.getId();
        var headless = new ScmDomainEvent.PullRequestCreated(ScmEventPayload.PullRequestData.from(pull), context);
        transactions.executeWithoutResult(status -> publisher.publishEvent(headless));
        transactions.executeWithoutResult(status -> publisher.publishEvent(headless));
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().getId());
        var item = writer.upsert(new ItemRegistration(
                fixture.workspace().getId(), ScmItemEvents.PULL_REQUEST, pull.getId(), holder.itemId(), null));
        // Without a version or a fence, a later read cannot prove it describes this work, so the occasion is withheld.
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT state || '|' || reason FROM review_occasion WHERE workspace_id=? AND item_id=?"
                                        + " AND item_version IS NULL",
                                String.class,
                                item.workspaceId(),
                                item.itemId()))
                .containsExactly("WITHHELD|OCCASION_EVIDENCE_UNAVAILABLE");
        assertThat(jdbc.queryForList(
                        "SELECT (removed_at IS NULL)::text FROM item WHERE workspace_id=? AND id=?",
                        String.class,
                        item.workspaceId(),
                        item.itemId()))
                .containsExactly("true");
        pull.setHeadRefOid("a".repeat(40));
        pulls.saveAndFlush(pull);
        var captured = sources.pin(item, null).version();
        var event = Objects.requireNonNull(transactions.execute(status -> {
            var current = pulls.findById(pullId).orElseThrow();
            var published =
                    new ScmDomainEvent.PullRequestCreated(ScmEventPayload.PullRequestData.from(current), context);
            publisher.publishEvent(published);
            return published;
        }));
        transactions.executeWithoutResult(status -> publisher.publishEvent(event));
        assertThat(jdbc.queryForList(
                        "SELECT name || '|' || COALESCE(item_version, 'none') || '|' || found_by FROM item_event"
                                + " WHERE workspace_id=? AND item_id=?",
                        String.class,
                        item.workspaceId(),
                        item.itemId()))
                .containsExactlyInAnyOrder(
                        "scm.pull_request.opened|none|SYNC", "scm.pull_request.opened|" + captured.value() + "|SYNC");
    }

    @Autowired
    private GitHubSubIssueSyncService subIssues;

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldChangeParentEvidenceAndRecordItsOccasionWhenATrackedChildClosesAndReopens(IdentityProviderType type) {
        var fixture = fixture(type);
        var unrelated = fixture(type);
        var parent = progressIssue(fixture, 20, null);
        var child = progressIssue(fixture, 21, parent);
        progressIssue(fixture, 22, parent);
        if (type == IdentityProviderType.GITHUB) {
            parent.setSubIssuesTotal(2);
            parent.setSubIssuesCompleted(0);
            parent.setSubIssuesPercentCompleted(0);
            issues.saveAndFlush(parent);
        }
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().getId());
        var item = writer.upsert(new ItemRegistration(
                fixture.workspace().getId(), ScmItemEvents.ISSUE, parent.getId(), holder.itemId(), null));
        var originalSnapshot = sources.pin(item, null);
        var original = originalSnapshot.version();
        var context = new EventContext(
                UUID.randomUUID(),
                Instant.now(),
                fixture.workspace().getId(),
                null,
                DataSource.WEBHOOK,
                "closed",
                UUID.randomUUID().toString(),
                type,
                fixture.author().getId());

        changeChildState(child.getId(), Issue.State.CLOSED, context, type);

        var closed = sources.pin(item, null).version();
        assertThat(closed).isNotEqualTo(original);
        assertThatThrownBy(() -> sources.pin(item, original))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
        assertThatThrownBy(() -> sources.capture(
                        originalSnapshot,
                        new CaptureRequest(
                                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(IssueContentSource.CORE), "3.4.0", 3)))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
        assertThat(jdbc.queryForList(
                        "SELECT item_version || '|' || found_by FROM item_event WHERE workspace_id=? AND item_id=? AND"
                                + " name=?",
                        String.class,
                        item.workspaceId(),
                        item.itemId(),
                        ScmItemEvents.ISSUE_UPDATED.value()))
                .containsExactly(closed.value() + "|WEBHOOK");
        assertThat(jdbc.queryForList(
                        "SELECT id FROM item_event WHERE workspace_id=?",
                        UUID.class,
                        unrelated.workspace().getId()))
                .isEmpty();

        changeChildState(child.getId(), Issue.State.OPEN, context, type);

        var reopened = sources.pin(item, null).version();
        assertThat(reopened).isNotEqualTo(closed);
        if (type == IdentityProviderType.GITLAB) assertThat(reopened).isEqualTo(original);
        assertThatThrownBy(() -> sources.pin(item, closed))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
        assertThat(jdbc.queryForList(
                        "SELECT item_version FROM item_event WHERE workspace_id=? AND item_id=? AND name=?",
                        String.class,
                        item.workspaceId(),
                        item.itemId(),
                        ScmItemEvents.ISSUE_UPDATED.value()))
                .containsExactlyInAnyOrder(reopened.value(), closed.value());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldVersionAuthoritativeProgressWithoutTreatingAnEmptyMirrorAsACompleteInventory(IdentityProviderType type) {
        var fixture = fixture(type);
        var parent = progressIssue(fixture, 30, null);
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().getId());
        var item = writer.upsert(new ItemRegistration(
                fixture.workspace().getId(), ScmItemEvents.ISSUE, parent.getId(), holder.itemId(), null));
        var unknown = sources.pin(item, null).version();
        parent.setLastSyncAt(Instant.now());
        issues.saveAndFlush(parent);
        assertThat(sources.pin(item, null).version()).isEqualTo(unknown);
        parent.setSubIssuesTotal(2);
        parent.setSubIssuesCompleted(0);
        issues.saveAndFlush(parent);
        var before = sources.pin(item, null).version();
        assertThat(before).isNotEqualTo(unknown);
        parent.setSubIssuesCompleted(1);
        issues.saveAndFlush(parent);
        assertThat(sources.pin(item, null).version()).isNotEqualTo(before);
        assertThatThrownBy(() -> sources.pin(item, before)).isInstanceOf(ItemCaptureException.class);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRetireCurrentParentResultsThroughTheNativeChildFlow(IdentityProviderType type) {
        var fixture = fixture(type);
        var parent = progressIssue(fixture, 40, null);
        var child = progressIssue(fixture, 41, parent);
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().getId());
        var item = writer.upsert(new ItemRegistration(
                fixture.workspace().getId(), ScmItemEvents.ISSUE, parent.getId(), holder.itemId(), null));
        var scenario = parentScenario(fixture, item);
        var other = resultData.scenario();
        var untouched =
                resultData.result(other, ResultOutcome.MET, Instant.now().minusSeconds(30));
        var prior =
                resultData.result(scenario, ResultOutcome.NOT_MET, Instant.now().minusSeconds(30));
        var closedContext = progressContext(fixture, type);
        changeChildState(child.getId(), Issue.State.CLOSED, closedContext, type);
        assertThat(results.findById(prior.getId()).orElseThrow().getEndReason())
                .isEqualTo(ResultEndReason.WORK_CHANGED);
        assertThat(results.findById(untouched.getId()).orElseThrow().getEndedAt())
                .isNull();
        var closedResult =
                resultData.result(scenario, ResultOutcome.MET, Instant.now().minusSeconds(1));
        changeChildState(child.getId(), Issue.State.OPEN, progressContext(fixture, type), type);
        assertThat(results.findById(closedResult.getId()).orElseThrow().getEndReason())
                .isEqualTo(ResultEndReason.WORK_CHANGED);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepPartialChildInventoryAsALowerBoundAfterAChildCloses(IdentityProviderType type) {
        var fixture = fixture(type);
        var parent = progressIssue(fixture, 50, null);
        var child = progressIssue(fixture, 51, parent);
        if (type == IdentityProviderType.GITHUB) {
            parent.setSubIssuesTotal(3);
            parent.setSubIssuesCompleted(0);
            issues.saveAndFlush(parent);
        }
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().getId());
        var item = writer.upsert(new ItemRegistration(
                fixture.workspace().getId(), ScmItemEvents.ISSUE, parent.getId(), holder.itemId(), null));
        changeChildState(child.getId(), Issue.State.CLOSED, progressContext(fixture, type), type);
        var snapshot = sources.pin(item, null);
        var captured = sources.capture(
                snapshot,
                new CaptureRequest(
                        UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(IssueContentSource.CORE), "3.4.0", 3));
        var metadata = new JsonMapper().readTree(captured.files().get("context/metadata.json"));
        assertThat(metadata.get("sub_issues_source").asString()).isEqualTo("children");
        assertThat(metadata.get("sub_issues_total").asLong()).isEqualTo(1);
        assertThat(metadata.get("sub_issues_completed").asLong()).isEqualTo(1);
        if (type == IdentityProviderType.GITHUB) {
            var stored = issues.findById(parent.getId()).orElseThrow();
            assertThat(stored.getSubIssuesTotal()).isEqualTo(3);
            assertThat(stored.getSubIssuesCompleted()).isNull();
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRetireAReopenedParentResultWhenTheSameChildClosesAgain(IdentityProviderType type) {
        var fixture = fixture(type);
        var parent = progressIssue(fixture, 60, null);
        var child = progressIssue(fixture, 61, parent);
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().getId());
        var item = writer.upsert(new ItemRegistration(
                fixture.workspace().getId(), ScmItemEvents.ISSUE, parent.getId(), holder.itemId(), null));
        var scenario = parentScenario(fixture, item);
        changeChildState(child.getId(), Issue.State.CLOSED, progressContext(fixture, type), type);
        var closedVersion = sources.pin(item, null).version();
        changeChildState(child.getId(), Issue.State.OPEN, progressContext(fixture, type), type);
        var reopenedVersion = sources.pin(item, null).version();
        assertThat(reopenedVersion).isNotEqualTo(closedVersion);
        var at = Instant.now();
        var reopened = resultData.result(scenario, ResultOutcome.MET, at, at, reopenedVersion.value());
        assertThat(results.forDevelopersSince(
                        item.workspaceId(), List.of(scenario.account().getId()), Instant.EPOCH, true))
                .extracting(row -> row.id())
                .containsExactly(reopened.getId());

        changeChildState(child.getId(), Issue.State.CLOSED, progressContext(fixture, type), type);

        assertThat(sources.pin(item, null).version()).isEqualTo(closedVersion);
        assertThat(results.forDevelopersSince(
                        item.workspaceId(), List.of(scenario.account().getId()), Instant.EPOCH, true))
                .isEmpty();
        assertThat(results.findById(reopened.getId()).orElseThrow().getEndReason())
                .isEqualTo(ResultEndReason.WORK_CHANGED);
    }

    @Autowired
    private ResultSourceAuthorization authorization;

    @Autowired
    private ResultVisibilityPolicy visibility;

    @Autowired
    private IdentityRepository identityRows;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private PracticeStandingService standings;

    @Test
    void shouldReadAStandingThroughTheRealSourceAtAFixedStatementCountWhenMoreResultsArriveOnTheWork() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        long workspaceId = fixture.workspace().getId();
        var issue = progressIssue(fixture, 150, null);
        var holder = importRepository(workspaceId, fixture.repository().getId());
        var item = writer.upsert(
                new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issue.getId(), holder.itemId(), null));
        var scenario = parentScenario(fixture, item);
        long developer = Objects.requireNonNull(scenario.account().getId());
        var start = Instant.now().minus(1, ChronoUnit.HOURS);
        List<Result> recorded = new ArrayList<>();
        Runnable more = () -> {
            for (int index = 0; index < 3; index++) {
                var at = start.plusSeconds(60L * recorded.size());
                if (!recorded.isEmpty()) resultData.end(recorded.getLast(), at);
                var result = resultData.result(
                        scenario, recorded.size() % 3 == 0 ? ResultOutcome.NOT_MET : ResultOutcome.MET, at);
                recorded.add(result);
                retainCompleteCustody(result);
            }
        };
        Supplier<Long> cost = () -> {
            var read = reads.measure(() -> standings
                    .getStandingSnapshots(workspaceId, developer, List.of(Instant.now()))
                    .getFirst());
            assertThat(read.value().practices().get(scenario.practice().getSlug()))
                    .satisfies(standing -> assertThat(standing.dto().standing())
                            .isNotIn(PracticeStanding.NOT_OBSERVED, PracticeStanding.NO_OPPORTUNITY));
            return read.cost().statements();
        };

        more.run();
        long few = cost.get();
        more.run();
        more.run();
        more.run();

        assertThat(cost.get()).isEqualTo(few);
    }

    /**
     * A read of many work items checks every item's source as its own check does, and reads what they share, here
     * their repository and their author, once. Every third item's work is deleted, so it is refused.
     */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldShareSourceReadsAndCheckEachWorkRowWhenAsked(IdentityProviderType type) {
        var fixture = fixture(type);
        long workspaceId = fixture.workspace().getId();
        var holder = importRepository(workspaceId, fixture.repository().getId());
        List<ItemRef> refs = new ArrayList<>();
        Runnable more = () -> {
            for (int index = 0; index < 3; index++) {
                var issue = progressIssue(fixture, 300 + refs.size(), null);
                if (refs.size() % 3 == 2) {
                    issue.setDeletedAt(Instant.now());
                    issues.saveAndFlush(issue);
                }
                refs.add(writer.upsert(
                        new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issue.getId(), holder.itemId(), null)));
            }
        };
        var purpose = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;
        var audience = SourceReadAudience.PROCESSING;
        Supplier<Long> cost = () -> {
            var read = reads.measure(() -> sourceAccess.prepareChecks(refs, purpose, audience).entrySet().stream()
                    .collect(Collectors.toMap(
                            entry -> entry.getKey().itemId(),
                            entry -> entry.getValue().getAsBoolean())));
            for (var ref : refs)
                assertThat(read.value())
                        .as("item %s", ref.itemId())
                        .containsEntry(
                                ref.itemId(), sourceAccess.permits(ref, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY));
            assertThat(read.value()).containsValues(true, false);
            return read.cost().statements();
        };

        more.run();
        long few = cost.get();
        more.run();
        more.run();

        // Each additional item reads its work row and checks the current monitor and connection.
        assertThat(cost.get()).isEqualTo(few + 18);

        var later = refs.get(1);
        var transferred = reads.measure(() -> {
            var checks = sourceAccess.prepareChecks(refs, purpose, audience);
            assertThat(Objects.requireNonNull(checks.get(refs.getFirst())).getAsBoolean())
                    .isTrue();
            CompletableFuture.runAsync(
                            () -> jdbc.update("UPDATE issue SET deleted_at = now() WHERE id = ?", later.sourceId()))
                    .join();
            return Objects.requireNonNull(checks.get(later)).getAsBoolean();
        });
        assertThat(transferred.value()).isFalse();
    }

    /**
     * In one read-only snapshot, as a page read runs ({@code PageReadSnapshot}), a second check of the same item reads
     * nothing: every check in it reads the same rows. Outside one, each check reads again, so a transfer that commits
     * between two checks refuses the later one (above).
     */
    @Test
    void shouldCheckAnItemOnceWhenItIsCheckedAgainInOneSnapshot() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        long workspaceId = fixture.workspace().getId();
        var holder = importRepository(workspaceId, fixture.repository().getId());
        var issue = progressIssue(fixture, 330, null);
        var ref = writer.upsert(
                new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issue.getId(), holder.itemId(), null));
        var purpose = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;
        var snapshot = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        // measure() reads in a READ COMMITTED transaction of its own; a page read's snapshot starts its own.
        snapshot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        var once = reads.measure(
                () -> Objects.requireNonNull(snapshot.execute(status -> sourceAccess.permits(ref, purpose))));
        var twice = reads.measure(() -> Objects.requireNonNull(snapshot.execute(status -> {
            assertThat(sourceAccess.permits(ref, purpose)).isTrue();
            return sourceAccess.permits(ref, purpose);
        })));

        assertThat(once.value()).isTrue();
        assertThat(twice.value()).isTrue();
        assertThat(twice.cost().statements())
                .as("statements of two checks of one item in one snapshot, %s", twice.sql())
                .isPositive()
                .isEqualTo(once.cost().statements());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRefuseTheNextResultWhenItsRepositoryIsWithdrawnDuringTheRead(IdentityProviderType type) {
        var fixture = fixture(type);
        long workspaceId = fixture.workspace().getId();
        var repository = fixture.repository();
        var holder = writer.importRoot(
                new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, repository.getId(), null, null),
                WorkspaceTestFixtures.sourceId(workspaceId));
        var firstWork = progressIssue(fixture, 310, null);
        var nextWork = progressIssue(fixture, 311, null);
        var firstItem = writer.upsert(
                new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, firstWork.getId(), holder.itemId(), null));
        var nextItem = writer.upsert(
                new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, nextWork.getId(), holder.itemId(), null));
        var at = Instant.now();
        var first = resultData.result(parentScenario(fixture, firstItem), ResultOutcome.MET, at);
        var next = resultData.result(parentScenario(fixture, nextItem), ResultOutcome.MET, at);
        retainCompleteCustody(first);
        retainCompleteCustody(next);

        var other = connectedWorkspace(type, fixture.provider().getServerUrl(), "still-monitors-" + UUID.randomUUID());
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                other, repository.getNameWithOwner(), repository.getNativeId()));
        long monitorId = monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), repository.getNameWithOwner())
                .orElseThrow()
                .getId();
        doAnswer(call -> {
                    var work = call.callRealMethod();
                    // Authorization already accepted the first result's repository. Revoke access before the next
                    // check.
                    CompletableFuture.runAsync(() -> monitors.deleteById(monitorId))
                            .join();
                    return work;
                })
                .when(itemAccess)
                .work(ScmItemEvents.ISSUE, firstWork.getId());

        var checked = authorization.checkAll(
                workspaceId, facts(List.of(first, next)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);

        assertThat(checked)
                .containsOnlyKeys(first.getId(), next.getId())
                .hasEntrySatisfying(
                        first.getId(), check -> assertThat(check.permitted()).isTrue())
                .hasEntrySatisfying(
                        next.getId(), check -> assertThat(check.permitted()).isFalse());
        assertThat(repositories.isMonitored(workspaceId, repository.getId())).isFalse();
        assertThat(repositories.isMonitored(other.getId(), repository.getId())).isTrue();
    }

    /**
     * A standings read is one snapshot ({@code PageReadSnapshot}). A repository withdrawn while it reads does not refuse
     * the results it checks after the withdrawal, so the page shows one state, the one at its start, never some results
     * from before and some from after. The next read sees the withdrawal. A check outside a page read sees it at once
     * ({@link #shouldRefuseTheNextResultWhenItsRepositoryIsWithdrawnDuringTheRead}).
     */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldReadOneStateWhenARepositoryIsWithdrawnDuringAStandingsRead(IdentityProviderType type) {
        var fixture = fixture(type);
        long workspaceId = fixture.workspace().getId();
        var repository = fixture.repository();
        var holder = writer.importRoot(
                new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, repository.getId(), null, null),
                WorkspaceTestFixtures.sourceId(workspaceId));
        var firstWork = progressIssue(fixture, 320, null);
        var nextWork = progressIssue(fixture, 321, null);
        var firstItem = writer.upsert(
                new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, firstWork.getId(), holder.itemId(), null));
        var nextItem = writer.upsert(
                new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, nextWork.getId(), holder.itemId(), null));
        var scenario = parentScenario(fixture, firstItem);
        var onNext = new ReviewIntegrationData.Scenario(
                scenario.workspace(),
                scenario.account(),
                scenario.practice(),
                itemRows.findByIdAndWorkspaceId(nextItem.itemId(), workspaceId).orElseThrow());
        var at = Instant.now().minus(1, ChronoUnit.HOURS);
        retainCompleteCustody(resultData.result(scenario, ResultOutcome.MET, at));
        retainCompleteCustody(resultData.result(onNext, ResultOutcome.MET, at.plusSeconds(1)));
        long monitorId = monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), repository.getNameWithOwner())
                .orElseThrow()
                .getId();
        long first = firstWork.getId();
        long next = nextWork.getId();
        var withdrawn = new AtomicBoolean();
        doAnswer(call -> {
                    var work = call.callRealMethod();
                    // Whichever work the read checks first, the other is checked after the withdrawal commits.
                    if (withdrawn.compareAndSet(false, true))
                        CompletableFuture.runAsync(() -> monitors.deleteById(monitorId))
                                .join();
                    return work;
                })
                .when(itemAccess)
                .work(eq(ScmItemEvents.ISSUE), longThat(id -> id == first || id == next));
        String slug = scenario.practice().getSlug();
        var developer = Jwt.withTokenValue("one-snapshot")
                .header("alg", "none")
                .subject(String.valueOf(scenario.account().getId()))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(developer));
        try {
            var during = strengths(standings.getStandings(workspaceId), slug);
            assertThat(withdrawn).isTrue();
            var after = strengths(standings.getStandings(workspaceId), slug);

            assertThat(during).as("both works, read as of the read's start").hasSize(2);
            assertThat(after).as("the next read, after the withdrawal").isEmpty();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static List<PracticeStandingResultDTO> strengths(List<PracticeStandingDTO> standings, String slug) {
        return standings.stream()
                .filter(standing -> standing.slug().equals(slug))
                .findFirst()
                .map(PracticeStandingDTO::strengths)
                .orElse(List.of());
    }

    /**
     * Outside a read-only snapshot, a check of an item reads again each time, so a change that commits between two
     * checks of the same item reaches the later one. Only a page read's snapshot keeps a verdict.
     */
    @Test
    void shouldCheckAnItemAgainWhenItIsCheckedAgainOutsideASnapshot() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        long workspaceId = fixture.workspace().getId();
        var holder = importRepository(workspaceId, fixture.repository().getId());
        var issue = progressIssue(fixture, 331, null);
        var ref = writer.upsert(
                new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issue.getId(), holder.itemId(), null));
        var purpose = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;
        var readCommitted = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        readCommitted.setReadOnly(true);

        var verdicts = readCommitted.execute(status -> {
            boolean before = sourceAccess.permits(ref, purpose);
            CompletableFuture.runAsync(
                            () -> jdbc.update("UPDATE issue SET deleted_at = now() WHERE id = ?", issue.getId()))
                    .join();
            return List.of(before, sourceAccess.permits(ref, purpose));
        });

        assertThat(verdicts).containsExactly(true, false);
    }

    private void retainCompleteCustody(Result result) {
        retainCustody(result, List.of());
    }

    private void retainCustody(Result result, List<PersonCopyIdentity> copied) {
        var complete = mapper.createObjectNode()
                .set("custody", mapper.valueToTree(new HistoryCustody(true, false, copied, List.of(), List.of())))
                .toString();
        // Only capture normally writes custody receipts.
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE review_item SET detail=coalesce(detail,'{}'::jsonb)||CAST(? AS jsonb) WHERE workspace_id=?"
                            + " AND (workspace_id,review_id,practice_id,item_id)=(SELECT"
                            + " workspace_id,review_id,practice_id,item_id FROM result WHERE id=?)",
                    complete,
                    result.getWorkspaceId(),
                    result.getId());
        });
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldCountAHumanStandingOverANoAiAuthorThroughTheRealSourceWhileEveryAiReadStaysRefused(
            IdentityProviderType type) {
        var fixture = fixture(type);
        long workspaceId = fixture.workspace().getId();
        var issue = progressIssue(fixture, 130, null);
        var holder = importRepository(workspaceId, fixture.repository().getId());
        var item = writer.upsert(
                new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issue.getId(), holder.itemId(), null));
        var scenario = parentScenario(fixture, item);
        var recorded =
                resultData.result(scenario, ResultOutcome.NOT_MET, Instant.now().minusSeconds(30));
        // The issue's author is another member, who chose No AI; the developer did not.
        var author = resultData.member(workspaceId);
        var identity = new Identity();
        identity.setAccount(author);
        identity.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        identity.setProviderUserKey(String.valueOf(fixture.author().getNativeId()));
        identityRows.saveAndFlush(identity);
        jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", author.getId());
        // Only migration writes historical rows; this one is carried over as an earlier review.
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE result SET evidence_version=0 WHERE workspace_id=? AND id=?",
                    workspaceId,
                    recorded.getId());
        });
        var row = results.findByIdAndWorkspaceId(recorded.getId(), workspaceId).orElseThrow();

        for (var purpose : SourceUsePurpose.values()) {
            assertThat(sourceAccess.permits(item, purpose)).isFalse();
            assertThat(authorization.permitsHistory(workspaceId, row.getId(), purpose))
                    .isFalse();
        }
        assertThat(sourceAccess.permits(
                        item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, SourceReadAudience.HUMAN_RECORDED_STANDING))
                .isTrue();
        assertThat(visibility.permitsStandingAt(workspaceId, facts(List.of(row)), Instant.now()))
                .containsExactly(row.getId());
        assertThat(visibility.permitsAt(
                        workspaceId, facts(List.of(row)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, Instant.now()))
                .isEmpty();

        // The work is gone from the source: the human standing loses it too.
        jdbc.update("UPDATE issue SET deleted_at=now() WHERE id=?", issue.getId());
        assertThat(sourceAccess.permits(
                        item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, SourceReadAudience.HUMAN_RECORDED_STANDING))
                .isFalse();
        assertThat(visibility.permitsStandingAt(workspaceId, facts(List.of(row)), Instant.now()))
                .isEmpty();
    }

    /** The real SQL of the subjects relation: roles that are no subject leave the work readable. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepWorkReadableWhenOnlyANonSubjectChoseNoAi(IdentityProviderType type) {
        var fixture = fixture(type);
        long workspaceId = fixture.workspace().getId();
        var pullRef = recordedPullRequest(fixture);
        long pullId = Objects.requireNonNull(pullRef.sourceId());
        var refusing = memberWithNoAi(fixture);
        jdbc.update("UPDATE issue SET merged_by_id=? WHERE id=?", refusing.getId(), pullId);
        jdbc.update("INSERT INTO issue_assignee(issue_id,user_id) VALUES (?,?)", pullId, refusing.getId());

        for (var purpose : SourceUsePurpose.values())
            assertThat(sourceAccess.permits(pullRef, purpose)).isTrue();
        assertThat(authorization.permitsItem(
                        workspaceId, pullRef.itemId(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();

        // The same person's commit on the pull request keeps its change from AI, and nothing else.
        commitOn(fixture, pullRef, refusing);

        for (var purpose : SourceUsePurpose.values())
            assertThat(sourceAccess.permits(pullRef, purpose)).isTrue();
        var other = recordedPullRequest(fixture, 42);
        var third = recordedPullRequest(fixture, 43);
        var two = reads.measure(
                () -> sourceAccess.partlyWithheld(List.of(pullRef, other), SourceReadAudience.PROCESSING));
        var three = reads.measure(
                () -> sourceAccess.partlyWithheld(List.of(pullRef, other, third), SourceReadAudience.PROCESSING));
        assertThat(two.value()).containsExactly(pullRef);
        assertThat(three.value()).containsExactly(pullRef);
        // A history read asks about all of its items at once. Both reads look up the refusing person and the author:
        // one pull request alone can stop at the refusing person.
        assertThat(three.cost().statements()).isEqualTo(two.cost().statements());
    }

    /** From the stored comments to the staged files and on to the delivery check, with the real source and access. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldCaptureAndDeliverAPullRequestWhoseCommenterChoseNoAi(IdentityProviderType type) {
        var fixture = fixture(type);
        long workspaceId = fixture.workspace().getId();
        var pullRef = recordedPullRequest(fixture);
        var refusing = memberWithNoAi(fixture);
        comment(fixture, pullRef, fixture.author(), "The author explains the change", "2026-10-01T11:00:00Z");
        comment(fixture, pullRef, refusing, "Words that no model may read", "2026-10-01T12:00:00Z");
        // A whole read of the discussion, so only the refusal leaves a part of it out.
        jdbc.update(
                "UPDATE issue SET discussion_read_whole=TRUE,discussion_unstored_notes='NONE' WHERE id=?",
                pullRef.sourceId());

        var captured = sources.capture(
                sources.pin(pullRef, null),
                new CaptureRequest(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        1,
                        Set.of(PullRequestContentSource.CORE, GeneralReviewCommentContentSource.KIND),
                        "3.4.0",
                        3));

        String comments = new String(
                Objects.requireNonNull(captured.files().get("context/general_comments.json")), StandardCharsets.UTF_8);
        assertThat(comments)
                .contains("The author explains the change", LeftOutWords.MARKER)
                .doesNotContain("Words that no model may read", refusing.getLogin());
        assertThat(captured.captureLimitations())
                .containsEntry(GeneralReviewCommentContentSource.KIND, List.of(LeftOutWords.LIMITATION));
        for (var purpose : SourceUsePurpose.values())
            assertThat(sourceAccess.permits(pullRef, purpose)).isTrue();
        assertThat(sourceAccess.partlyWithheld(List.of(pullRef), SourceReadAudience.PROCESSING))
                .isEmpty();
        assertThat(authorization.permitsItem(
                        workspaceId, pullRef.itemId(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
    }

    private void comment(Fixture fixture, ItemRef pullRef, User author, String body, String createdAt) {
        jdbc.update(
                """
                INSERT INTO issue_comment(native_id,provider_id,issue_id,body,html_url,author_association,created_at,author_id)
                VALUES (?,?,?,?,?,'MEMBER',?,?)
                """,
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                fixture.provider().getId(),
                pullRef.sourceId(),
                body,
                "https://example.test/comment/" + UUID.randomUUID(),
                Timestamp.from(Instant.parse(createdAt)),
                author.getId());
    }

    /** A part of the work that its people keep from AI holds back the results that rest on it, and no others. */
    @Test
    void shouldDeliverADescriptionOnlyResultButNotADiffResultWhenACommitAuthorChoseNoAi() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        commitOn(fixture, pullRef, memberWithNoAi(fixture));
        var result = resultOn(fixture, pullRef, fixture.author());
        retainCompleteCustody(result);

        assertThat(deliverable(result)).isFalse();

        citeOnly(result, PullRequestContentSource.CORE);
        assertThat(deliverable(result)).isTrue();
    }

    /** The commits that are stored now can differ from those that the review read. */
    @Test
    void shouldHoldBackADiffResultWhileAPersonWhoMadeTheChangeRefusesAlsoWithoutAStoredCommit() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        var maker = person(fixture, "maker");
        var account = link(fixture, maker, resultData.member(pullRef.workspaceId()));
        var result = resultOn(fixture, pullRef, fixture.author());
        retainCustody(result, copy(fixture, maker).withMadeChange(true));
        // The receipt of the capture is emptied before the result goes.
        jdbc.update(
                "UPDATE review_item SET job_id=? WHERE workspace_id=? AND"
                        + " (workspace_id,review_id,practice_id,item_id)=(SELECT"
                        + " workspace_id,review_id,practice_id,item_id FROM result WHERE id=?)",
                resultData.job(result),
                result.getWorkspaceId(),
                result.getId());
        jdbc.update(
                "INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload) SELECT"
                        + " gen_random_uuid(),workspace_id,job_id,'ERASED','{}' FROM review_item WHERE"
                        + " (workspace_id,review_id,practice_id,item_id)=(SELECT"
                        + " workspace_id,review_id,practice_id,item_id FROM result WHERE id=?)",
                result.getId());
        assertThat(deliverable(result)).isTrue();
        assertThat(standing(result)).isTrue();

        refuse(account);
        assertThat(deliverable(result)).isFalse();
        // A person reads what an earlier review recorded, and that is no new use of AI.
        assertThat(standing(result)).isTrue();
        jdbc.update("UPDATE account SET ai_choice='CLOUD',ai_choice_at=now() WHERE id=?", account.getId());
        assertThat(deliverable(result)).isTrue();

        jdbc.update("UPDATE account SET status='BLOCKED' WHERE id=?", account.getId());
        assertThat(deliverable(result)).isFalse();
        assertThat(standing(result)).isFalse();

        citeOnly(result, PullRequestContentSource.CORE);
        assertThat(deliverable(result)).isTrue();
        assertThat(standing(results.findById(result.getId()).orElseThrow())).isTrue();
    }

    @Test
    void shouldDeliverADiffResultWhenAPersonWhoMadeNoneOfTheChangeRefusesOrIsBlocked() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        var commenter = person(fixture, "commenter");
        var account = link(fixture, commenter, resultData.member(pullRef.workspaceId()));
        var result = resultOn(fixture, pullRef, fixture.author());
        retainCustody(result, copy(fixture, commenter).withMadeChange(false));

        refuse(account);
        assertThat(deliverable(result)).isTrue();
        jdbc.update("UPDATE account SET ai_choice='CLOUD',status='BLOCKED' WHERE id=?", account.getId());
        assertThat(deliverable(result)).isTrue();
    }

    /** The mark is read when the result is read: an erasure can set it long after the review. */
    @Test
    void shouldHoldBackADiffResultWithoutKnownMakersWhenAnErasureTookAnAuthorOffTheChange() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        var author = person(fixture, "author");
        commitOn(fixture, pullRef, author);
        var earlier = resultOn(fixture, pullRef, fixture.author());
        retainCustody(earlier, copy(fixture, author));
        var known = resultOn(fixture, pullRef, person(fixture, "developer"));
        retainCustody(known, copy(fixture, author).withMadeChange(true));

        // Neither a commit without a message nor an erased committer takes an author off the change.
        jdbc.update(
                "UPDATE git_commit SET message='',committer_erased=true WHERE id IN (SELECT commit_id FROM"
                        + " commit_pull_request WHERE pull_request_id=?)",
                pullRef.sourceId());
        assertThat(sourceAccess.partlyErased(List.of(pullRef))).isEmpty();
        assertThat(deliverable(earlier)).isTrue();

        jdbc.update(
                "UPDATE git_commit SET authored_text_erased=true WHERE id IN (SELECT commit_id FROM"
                        + " commit_pull_request WHERE pull_request_id=?)",
                pullRef.sourceId());
        var submitted = recordedReview(fixture, pullRef);
        assertThat(sourceAccess.partlyErased(List.of(pullRef, submitted, recordedPullRequest(fixture, 42))))
                .containsExactlyInAnyOrder(pullRef, submitted);
        assertThat(deliverable(earlier)).isFalse();
        assertThat(standing(earlier)).isFalse();
        assertThat(deliverable(known)).isTrue();

        citeOnly(earlier, PullRequestContentSource.CORE);
        assertThat(deliverable(earlier)).isTrue();
    }

    /**
     * An erased person refused nothing before, so only the stored commits lead to the results about a change that they
     * wrote with another developer.
     */
    @Test
    void shouldEraseAnEarlierResultOfAnotherDeveloperOnlyWhenItCouldReadAChangeThatThePersonWrote() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        var coAuthor = person(fixture, "co-author");
        var committer = person(fixture, "committer");
        var author = person(fixture, "author");
        var authorOnlyAsContributor = person(fixture, "contributor");
        var shared = commit(fixture, "a", author, committer);
        contributors.upsertContributor(shared.getId(), coAuthor.getId(), "CO_AUTHOR", "C", "c@example.com", 1);
        contributors.upsertContributor(shared.getId(), committer.getId(), "COMMITTER", "D", "d@example.com", 2);
        contributors.upsertContributor(
                shared.getId(), authorOnlyAsContributor.getId(), "AUTHOR", "E", "e@example.com", 0);
        jdbc.update(
                "INSERT INTO commit_pull_request(commit_id,pull_request_id) VALUES (?,?)",
                shared.getId(),
                pullRef.sourceId());
        var earlier = resultOn(fixture, pullRef, fixture.author());
        retainCustody(earlier, copy(fixture, fixture.author()));
        var withoutRecord = resultOn(fixture, pullRef, person(fixture, "second"));
        var onSubmittedReview = resultOn(fixture, recordedReview(fixture, pullRef), person(fixture, "seventh"));
        var titleOnly = resultOn(fixture, pullRef, person(fixture, "third"));
        citeOnly(titleOnly, PullRequestContentSource.CORE);
        var known = resultOn(fixture, pullRef, person(fixture, "fourth"));
        retainCustody(known, copy(fixture, fixture.author()).withMadeChange(false));
        var unnamedSource = resultOn(fixture, pullRef, person(fixture, "eighth"));
        var migrated = resultOn(fixture, pullRef, person(fixture, "fifth"));
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update("UPDATE result SET evidence_version=0 WHERE id=?", migrated.getId());
            jdbc.update(
                    "UPDATE result SET source_kinds=NULL,evidence=evidence #- '{citations,0,sourceKind}' WHERE id=?",
                    unnamedSource.getId());
        });
        var ofOthers = resultOn(fixture, recordedPullRequest(fixture, 42), person(fixture, "sixth"));

        assertThat(List.of(coAuthor, author, authorOnlyAsContributor))
                .allSatisfy(writer -> assertThat(unattributed.of(scopeOf(fixture, writer)))
                        .containsExactlyInAnyOrder(
                                earlier.getId(),
                                withoutRecord.getId(),
                                onSubmittedReview.getId(),
                                unnamedSource.getId()));
        assertThat(unattributed.of(scopeOf(fixture, committer))).isEmpty();

        erase(fixture, coAuthor);

        assertThat(List.of(earlier, withoutRecord, onSubmittedReview, unnamedSource))
                .allSatisfy(result -> assertThat(stored(result)).isFalse());
        assertThat(List.of(titleOnly, known, migrated, ofOthers))
                .allSatisfy(result -> assertThat(stored(result)).isTrue());
    }

    /** The erasure of the commit decides alike: it takes an author without a link off only for the same email. */
    @Test
    void shouldEraseAnEarlierResultForALinkedCommitterOnlyWhenTheUnlinkedAuthorHasTheSameEmail() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var committer = person(fixture, "committer");
        var own = committedBy(fixture, recordedPullRequest(fixture), "a", committer, "Person@Example.com");
        var ofAnother = committedBy(fixture, recordedPullRequest(fixture, 42), "b", committer, "other@example.com");

        assertThat(unattributed.of(scopeOf(fixture, committer))).containsExactly(own.getId());

        erase(fixture, committer);

        assertThat(stored(own)).isFalse();
        assertThat(stored(ofAnother)).isTrue();
        assertThat(jdbc.queryForList(
                        "SELECT authored_text_erased FROM git_commit WHERE repository_id=? ORDER BY sha",
                        Boolean.class,
                        fixture.repository().getId()))
                .containsExactly(true, false);
    }

    /** An earlier result about a change whose one commit links nobody as its author. */
    private Result committedBy(Fixture fixture, ItemRef pullRef, String digit, User committer, String authorEmail) {
        var commit = commit(fixture, digit, null, committer);
        jdbc.update(
                "UPDATE git_commit SET author_email=?,committer_email='person@example.com' WHERE id=?",
                authorEmail,
                commit.getId());
        jdbc.update(
                "INSERT INTO commit_pull_request(commit_id,pull_request_id) VALUES (?,?)",
                commit.getId(),
                pullRef.sourceId());
        return resultOn(fixture, pullRef, person(fixture, "developer-" + digit));
    }

    private boolean stored(Result result) {
        return results.findByIdAndWorkspaceId(result.getId(), result.getWorkspaceId())
                .isPresent();
    }

    private static PersonScope scopeOf(Fixture fixture, User person) {
        return new PersonScope(null, List.of(identityOf(fixture, person)), List.of(person.getId()));
    }

    private static PersonIdentity identityOf(Fixture fixture, User person) {
        return new PersonIdentity(
                Objects.requireNonNull(fixture.provider().getId()), Long.toString(person.getNativeId()), null);
    }

    private void erase(Fixture fixture, User person) {
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var erasure = personData
                .preview(adminId, null, List.of(identityOf(fixture, person)))
                .request();
        personData.requestErasure(erasure.getId(), adminId, true, false);
        personData.run(erasure.getId());
        assertThat(personData.get(erasure.getId()).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private void retainCustody(Result result, PersonCopyIdentity copied) {
        retainCompleteCustody(result);
        practiceModel.copied(result, copied);
    }

    private boolean standing(Result result) {
        return !authorization
                .permitsHumanStanding(result.getWorkspaceId(), List.of(result.facts()))
                .isEmpty();
    }

    @Test
    void shouldHoldBackAResultWhosePracticeCouldReadTheDiffThoughItCitesOnlyTheDescription() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        commitOn(fixture, pullRef, memberWithNoAi(fixture));
        var declaring =
                scenario(fixture, pullRef, withSources(PullRequestContentSource.CORE, PullRequestContentSource.DIFF));
        link(fixture, fixture.author(), declaring.account());
        var result =
                resultData.result(declaring, ResultOutcome.MET, Instant.now().minusSeconds(30));
        retainCompleteCustody(result);
        citeOnly(result, PullRequestContentSource.CORE);

        assertThat(deliverable(result)).isFalse();
    }

    private static PracticeDefinition withSources(SourceKind... kinds) {
        var base = DefinitionTestFixtures.definition(
                ScmItemEvents.PULL_REQUEST, "Explain the change", "Check the description.", null);
        return new PracticeDefinition(
                base.name(),
                base.reviewOn(),
                base.appliesWhen(),
                base.about(),
                new PracticeReads(Arrays.stream(kinds)
                        .map(kind -> new PracticeReadSource(kind, ReadNeed.REQUIRED))
                        .toList()),
                base.reviewedBy(),
                base.criteria(),
                base.script(),
                base.lineNotes(),
                base.guidance());
    }

    @Test
    void shouldDeliverADescriptionOnlyResultWhoseCaptureNamedARefusingCommitAuthor() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        var refusing = memberWithNoAi(fixture);
        commitOn(fixture, pullRef, refusing);
        var result = resultOn(fixture, pullRef, fixture.author());
        citeOnly(result, PullRequestContentSource.CORE);
        retainCustody(result, List.of(copy(fixture, fixture.author()), copy(fixture, refusing)));

        assertThat(deliverable(result)).isTrue();
    }

    @Test
    void shouldDeliverAResultAboutTheAuthorWhenOnlyACommenterChoseNoAi() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        var refusing = memberWithNoAi(fixture);
        var result = resultOn(fixture, pullRef, fixture.author());
        citeOnly(result, PullRequestContentSource.CORE);
        retainCustody(result, List.of(copy(fixture, fixture.author()), copy(fixture, refusing)));

        assertThat(deliverable(result)).isTrue();
    }

    @Test
    void shouldDeliverAReviewResultWhenThePullRequestAuthorChoseNoAi() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        var reviewer = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "reviewer-" + UUID.randomUUID(),
                fixture.provider()));
        var review = new PullRequestReview();
        review.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        review.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        review.setPullRequest(
                pulls.findById(Objects.requireNonNull(pullRef.sourceId())).orElseThrow());
        review.setAuthor(reviewer);
        review.setBody("Review words");
        review.setState(PullRequestReview.State.COMMENTED);
        review.setHtmlUrl(fixture.repository().getHtmlUrl() + "/pull/41#review");
        review.setCommitId("e".repeat(40));
        review.setSubmittedAt(Instant.parse("2026-10-01T11:00:00Z"));
        review = reviews.saveAndFlush(review);
        var reviewRef = writer.upsert(new ItemRegistration(
                pullRef.workspaceId(), ScmItemEvents.PULL_REQUEST_REVIEW, review.getId(), pullRef.itemId(), null));
        refuse(link(fixture, fixture.author(), resultData.member(pullRef.workspaceId())));
        var scenario = parentScenario(fixture, reviewRef);
        link(fixture, reviewer, scenario.account());
        var result =
                resultData.result(scenario, ResultOutcome.MET, Instant.now().minusSeconds(30));
        citeOnly(result, PullRequestContentSource.CORE);
        retainCustody(result, List.of(copy(fixture, reviewer), copy(fixture, fixture.author())));

        assertThat(deliverable(result)).isTrue();
        // A review is titled after its pull request, and that title is the refusing author's words.
        var title = Objects.requireNonNull(sources.labels(reviewRef.workspaceId(), List.of(reviewRef))
                        .get(reviewRef.itemId()))
                .title();
        assertThat(Objects.requireNonNull(sources.modelLabels(reviewRef.workspaceId(), List.of(reviewRef))
                                .get(reviewRef.itemId()))
                        .title())
                .isNotEqualTo(title);
    }

    private boolean deliverable(Result result) {
        return authorization.permits(
                result.getWorkspaceId(), result.getId(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
    }

    /** A result about {@code developer}, whose provider identity is linked to the account that the result names. */
    private Result resultOn(Fixture fixture, ItemRef item, User developer) {
        var scenario = parentScenario(fixture, item);
        link(fixture, developer, scenario.account());
        return resultData.result(scenario, ResultOutcome.MET, Instant.now().minusSeconds(30));
    }

    /** Points the result's one citation at {@code kind}, as a review that never read the change records it. */
    private void citeOnly(Result result, SourceKind kind) {
        // Only admission writes evidence.
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE result SET evidence=jsonb_set(evidence,'{citations,0,sourceKind}',to_jsonb(CAST(? AS"
                            + " text))),source_kinds=ARRAY[CAST(? AS text)] WHERE workspace_id=? AND id=?",
                    kind.value(),
                    kind.value(),
                    result.getWorkspaceId(),
                    result.getId());
        });
    }

    private void commitOn(Fixture fixture, ItemRef pullRef, User author) {
        var commit = new Commit();
        commit.setSha("c".repeat(40));
        commit.setMessage("Part of the change");
        commit.setAuthoredAt(Instant.now());
        commit.setCommittedAt(Instant.now());
        commit.setRepository(fixture.repository());
        commit.setAuthor(author);
        Long commitId = commits.saveAndFlush(commit).getId();
        jdbc.update(
                "INSERT INTO commit_pull_request(commit_id,pull_request_id) VALUES (?,?)",
                commitId,
                pullRef.sourceId());
    }

    private static PersonCopyIdentity copy(Fixture fixture, User person) {
        return new PersonCopyIdentity(
                fixture.provider().getType().name(),
                fixture.provider().getServerUrl(),
                String.valueOf(person.getNativeId()),
                null);
    }

    private Account link(Fixture fixture, User user, Account account) {
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        identity.setProviderUserKey(String.valueOf(user.getNativeId()));
        identityRows.saveAndFlush(identity);
        return account;
    }

    private void refuse(Account account) {
        jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", account.getId());
    }

    private User memberWithNoAi(Fixture fixture) {
        var user = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "refuser-" + UUID.randomUUID(),
                fixture.provider()));
        refuse(link(fixture, user, resultData.member(fixture.workspace().getId())));
        return user;
    }

    private ReviewIntegrationData.Scenario parentScenario(Fixture fixture, ItemRef item) {
        var definition = DefinitionTestFixtures.definition(
                item.kind(), "Track parent progress", "Check tracked progress.", null);
        // A submitted review has its own event, and only its reviewer can be the person a practice is about.
        if (item.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW))
            definition = DefinitionTestFixtures.withAbout(
                    DefinitionTestFixtures.withReviewOn(
                            definition, new ReviewOn(List.of(ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED), Map.of())),
                    AboutRole.REVIEWER);
        return scenario(fixture, item, definition);
    }

    private ReviewIntegrationData.Scenario scenario(Fixture fixture, ItemRef item, PracticeDefinition definition) {
        var account = resultData.member(item.workspaceId());
        var practice = practiceVersions.create(new PracticeVersionService.NewPractice(
                fixture.workspace().getId(),
                "progress-" + UUID.randomUUID(),
                item.kind(),
                definition,
                null,
                0,
                account.getId()));
        var scenario = new ReviewIntegrationData.Scenario(
                fixture.workspace(),
                account,
                practice,
                itemRows.findByIdAndWorkspaceId(item.itemId(), item.workspaceId())
                        .orElseThrow());
        return scenario;
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepUnavailableSourceVisibilityDistinctFromAnItemTombstone(IdentityProviderType type) {
        var fixture = fixture(type);
        var parent = progressIssue(fixture, 70, null);
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().getId());
        var item = writer.upsert(new ItemRegistration(
                fixture.workspace().getId(), ScmItemEvents.ISSUE, parent.getId(), holder.itemId(), null));
        var canonical = sources.pin(item, null).version();
        var scenario = parentScenario(fixture, item);
        var at = Instant.now();
        var current = resultData.result(scenario, ResultOutcome.MET, at, at, canonical.value());
        var monitor = monitors.findByWorkspaceIdAndConnectionIdAndNameWithOwnerIgnoreCase(
                        item.workspaceId(),
                        WorkspaceTestFixtures.sourceId(item.workspaceId()),
                        fixture.repository().getNameWithOwner())
                .orElseThrow();
        monitor.setNativeId(fixture.repository().getNativeId() == 13L ? 14L : 13L);
        monitors.saveAndFlush(monitor);
        assertUnavailable(item, ItemCaptureCode.ITEM_NOT_VISIBLE);

        transactions.executeWithoutResult(
                ignored -> publisher.publishEvent(new ItemSourceObserved(item.workspaceId(), item.itemId())));

        assertThat(results.findById(current.getId()).orElseThrow().getEndedAt()).isNull();
        assertThat(itemRows.findByIdAndWorkspaceId(item.itemId(), item.workspaceId())
                        .orElseThrow()
                        .getRemovedAt())
                .isNull();
        monitor.setNativeId(fixture.repository().getNativeId());
        monitors.saveAndFlush(monitor);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRefuseStoredWorkWhileItsConnectionIsDisconnected(IdentityProviderType type) {
        var fixture = fixture(type);
        long workspaceId = fixture.workspace().getId();
        var issue = progressIssue(fixture, 74, null);
        var holder = importRepository(workspaceId, fixture.repository().getId());
        var item = writer.upsert(
                new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issue.getId(), holder.itemId(), null));
        assertThat(sourceAccess.permits(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        var connection = connections
                .findActive(workspaceId, Objects.requireNonNull(IntegrationKind.of(type)))
                .orElseThrow();

        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connection = connections.saveAndFlush(connection);

        assertThat(sourceAccess.permits(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        assertUnavailable(item, ItemCaptureCode.ITEM_NOT_VISIBLE);

        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        assertThat(sourceAccess.permits(item, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
    }

    @Test
    void shouldRefuseSourceAndDeliveryOfAStoppedGitLabProjectAndKeepItsHistoryThroughRemove() {
        var fixture = fixture(IdentityProviderType.GITLAB);
        long workspaceId = fixture.workspace().getId();
        var issue = progressIssue(fixture, 72, null);
        var holder = importRepository(workspaceId, fixture.repository().getId());
        var item = writer.upsert(
                new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issue.getId(), holder.itemId(), null));
        var canonical = sources.pin(item, null).version();
        var scenario = parentScenario(fixture, item);
        var at = Instant.now();
        var result = resultData.result(scenario, ResultOutcome.MET, at, at, canonical.value());
        var pending = feedbackRows.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .reviewId(result.getReviewId())
                .itemKind(item.kind().value())
                .itemId(item.itemId())
                .developerId(Objects.requireNonNull(scenario.account().getId()))
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.READY)
                .body("Track the remaining child work.")
                .createdAt(at)
                .build());
        confirmPublic(workspaceId);
        var ordered = targets.resolve(pending);
        assertThat(ordered.reachable().subject())
                .isEqualTo(fixture.repository().getNameWithOwner() + "#" + issue.getNumber());

        monitorService.removeRepositoryFromMonitor(
                fixture.workspace().getWorkspaceSlug(),
                WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                fixture.repository().getNameWithOwner());

        assertThat(monitored.repositories(workspaceId)).doesNotContainKey(holder.itemId());
        assertThatThrownBy(() -> sources.pin(item, null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
        assertThatThrownBy(() -> targets.resolve(pending))
                .isInstanceOfSatisfying(
                        FeedbackTargetResolver.TargetUnavailable.class,
                        refused -> assertThat(refused.reason()).isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE));
        var stoppedAfterTheOrder = targets.current(ordered);
        assertThatThrownBy(stoppedAfterTheOrder::reachable).isInstanceOf(FeedbackNotSentException.class);
        assertThat(itemRows.findByIdAndWorkspaceId(holder.itemId(), workspaceId))
                .hasValueSatisfying(kept -> assertThat(kept.getRemovedAt()).isNull());

        var stopped = stoppedProjects.getStoppedProjects(workspaceId, WorkspaceTestFixtures.sourceId(workspaceId));
        assertThat(stopped)
                .singleElement()
                .satisfies(
                        project -> assertThat(project.repositoryItemId()).isEqualTo(String.valueOf(holder.itemId())));
        stoppedProjects.removeStoppedProject(
                workspaceId,
                WorkspaceTestFixtures.sourceId(workspaceId),
                holder.itemId(),
                stopped.getFirst().stopReceipt());

        assertThat(itemRows.findByIdAndWorkspaceId(holder.itemId(), workspaceId))
                .hasValueSatisfying(
                        removed -> assertThat(removed.getRemovedAt()).isNotNull());
        assertThat(repositories.findById(fixture.repository().getId())).isEmpty();
        assertThat(results.findById(result.getId()))
                .hasValueSatisfying(kept -> assertThat(kept.getEndedAt()).isNull());
        assertThat(feedbackRows.findById(pending.getId()))
                .hasValueSatisfying(kept -> assertThat(kept.getState()).isEqualTo(FeedbackState.READY));
        assertThat(itemRows.findByIdAndWorkspaceId(item.itemId(), workspaceId)).isPresent();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRedeliverACoalescedSourceObservationAgainstCurrentFacts(IdentityProviderType type) {
        var setup = progressFixture(type, 80);
        var item = setup.item();
        changeChildState(setup.child().getId(), Issue.State.CLOSED, progressContext(setup.fixture(), type), type);
        var closed = sources.pin(item, null).version();
        changeChildState(setup.child().getId(), Issue.State.OPEN, progressContext(setup.fixture(), type), type);
        var reopened = sources.pin(item, null).version();
        var at = Instant.now();
        var current = resultData.result(setup.scenario(), ResultOutcome.MET, at, at, reopened.value());
        var occasions = jdbc.queryForList(
                "SELECT id FROM item_event WHERE workspace_id=? AND item_id=?",
                UUID.class,
                item.workspaceId(),
                item.itemId());
        transactions.executeWithoutResult(
                ignored -> doThrow(new IllegalStateException("Planned source observation failure"))
                        .doCallRealMethod()
                        .when(currentness)
                        .stale(item.workspaceId(), item.itemId()));

        changeChildState(setup.child().getId(), Issue.State.CLOSED, progressContext(setup.fixture(), type), type);

        assertThat(sourcePublications(item)).isEmpty();
        assertThat(results.findById(current.getId()).orElseThrow().getEndedAt()).isNull();
        var missed = pendingCheck(item, null);
        // Replay the old wake after the work changed again. It must read today's source.
        changeChildState(setup.child().getId(), Issue.State.OPEN, progressContext(setup.fixture(), type), type);
        driver.run(item.workspaceId(), item.itemId(), missed, Instant.now().plusSeconds(301), true, Instant.EPOCH);
        assertThat(results.findById(current.getId()).orElseThrow().getEndedAt()).isNull();

        changeChildState(setup.child().getId(), Issue.State.CLOSED, progressContext(setup.fixture(), type), type);
        var endedAt = results.findById(current.getId()).orElseThrow().getEndedAt();
        assertThat(endedAt).isNotNull();
        at = Instant.now();
        var matching = resultData.result(setup.scenario(), ResultOutcome.MET, at, at, closed.value());
        transactions.executeWithoutResult(
                ignored -> publisher.publishEvent(new ItemSourceObserved(item.workspaceId(), item.itemId())));
        assertThat(results.findById(matching.getId()).orElseThrow().getEndedAt())
                .isNull();
        assertThat(results.findById(current.getId()).orElseThrow().getEndedAt()).isEqualTo(endedAt);
        assertThat(jdbc.queryForList(
                        "SELECT id FROM item_event WHERE workspace_id=? AND item_id=?",
                        UUID.class,
                        item.workspaceId(),
                        item.itemId()))
                .containsExactlyInAnyOrderElementsOf(occasions);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRollBackTheSourceMutationAndItsCoalescedPublicationTogether(IdentityProviderType type) {
        var setup = progressFixture(type, 90);
        var item = setup.item();
        changeChildState(setup.child().getId(), Issue.State.CLOSED, progressContext(setup.fixture(), type), type);
        changeChildState(setup.child().getId(), Issue.State.OPEN, progressContext(setup.fixture(), type), type);
        var reopened = sources.pin(item, null).version();
        var at = Instant.now();
        var current = resultData.result(setup.scenario(), ResultOutcome.MET, at, at, reopened.value());

        transactions.executeWithoutResult(status -> {
            writer.lock(item.workspaceId(), item.itemId());
            var child = issues.findById(setup.child().getId()).orElseThrow();
            child.setState(Issue.State.CLOSED);
            issues.saveAndFlush(child);
            var version = sources.pin(item, null).version();
            writer.record(new ItemEventInput(
                    item.workspaceId(),
                    item.itemId(),
                    ScmItemEvents.ISSUE_UPDATED,
                    version.value(),
                    Instant.now(),
                    FoundBy.SYNC,
                    null,
                    null));
            assertThat(sourcePublications(item)).hasSize(1);
            status.setRollbackOnly();
        });

        assertThat(sourcePublications(item)).isEmpty();
        assertThat(issues.findById(setup.child().getId()).orElseThrow().getState())
                .isEqualTo(Issue.State.OPEN);
        assertThat(sources.pin(item, null).version()).isEqualTo(reopened);
        assertThat(results.findById(current.getId()).orElseThrow().getEndedAt()).isNull();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldReconcileAnExpiredOccasionWhenItsDurablePublicationIsRetried(IdentityProviderType type) {
        var setup = progressFixture(type, 100);
        var item = setup.item();
        var version = sources.pin(item, null).version();
        var at = Instant.now();
        var current = resultData.result(setup.scenario(), ResultOutcome.MET, at, at, version.value());
        transactions.executeWithoutResult(
                ignored -> doThrow(new IllegalStateException("Planned recorded occasion failure"))
                        .doCallRealMethod()
                        .when(currentness)
                        .stale(item.workspaceId(), item.itemId()));

        changeChildState(setup.child().getId(), Issue.State.CLOSED, progressContext(setup.fixture(), type), type);

        var occasionId = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM item_event WHERE workspace_id=? AND item_id=?",
                UUID.class,
                item.workspaceId(),
                item.itemId()));
        assertThat(occasionId).isNotNull();
        assertThat(results.findById(current.getId()).orElseThrow().getEndedAt()).isNull();
        var missed = pendingCheck(item, occasionId);
        // Apply the reaper's terminal transition only to this fixture's delayed occasion.
        assertThat(decisions.decide(
                        item.workspaceId(),
                        occasionId,
                        ItemEventState.RECORDED,
                        ItemEventState.EXPIRED,
                        ReviewRequestReason.PENDING_DEADLINE_EXCEEDED))
                .isTrue();

        driver.run(item.workspaceId(), item.itemId(), missed, Instant.now().plusSeconds(301), true, Instant.EPOCH);
        assertThat(dueChecks(item)).doesNotContain(missed);
        assertThat(results.findById(current.getId()).orElseThrow().getEndReason())
                .isEqualTo(ResultEndReason.WORK_CHANGED);
        assertThat(events.findByIdAndWorkspaceId(occasionId, item.workspaceId())
                        .map(OccasionHistory::of)
                        .orElseThrow()
                        .getState())
                .isEqualTo(ItemEventState.EXPIRED);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review WHERE workspace_id=? AND event_id=?",
                        Long.class,
                        item.workspaceId(),
                        occasionId))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM event_publication WHERE event_type=?"
                                + " AND serialized_event::jsonb->>'eventId'=?",
                        Long.class,
                        ItemEventRecorded.class.getName(),
                        occasionId.toString()))
                .isZero();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepChangedLabelEvidenceHistoricalWithoutInventingANewOccasion(IdentityProviderType type) {
        var setup = progressFixture(type, 110);
        var item = setup.item();
        var before = sources.pin(item, null).version();
        var at = Instant.now().minusSeconds(10);
        var current = resultData.result(setup.scenario(), ResultOutcome.MET, at, at, before.value());
        transactions.executeWithoutResult(ignored -> {
            var parent =
                    issues.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
            var label = new Label();
            label.setProviderId(
                    Objects.requireNonNull(setup.fixture().provider().getId()));
            label.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
            label.setRepository(setup.fixture().repository());
            label.setName("triaged");
            label.setColor("abcdef");
            label = labels.saveAndFlush(label);
            parent.getLabels().add(label);
            issues.saveAndFlush(parent);
            publisher.publishEvent(new ScmDomainEvent.IssueLabeled(
                    ScmEventPayload.IssueData.from(parent),
                    ScmEventPayload.LabelData.from(label),
                    progressContext(setup.fixture(), type)));
        });
        assertThat(sources.pin(item, null).version()).isNotEqualTo(before);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM item_event WHERE workspace_id=? AND item_id=?",
                        Long.class,
                        item.workspaceId(),
                        item.itemId()))
                .isZero();

        var reason =
                transactions.execute(ignored -> currentness.prepareClaim(item.workspaceId(), current, Instant.now()));

        assertThat(reason).isEqualTo(ResultEndReason.WORK_CHANGED);
        assertThat(results.findById(current.getId()).orElseThrow().getEndReason())
                .isEqualTo(ResultEndReason.WORK_CHANGED);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldDatePullRequestWordsToTheirCaptureWithoutClaimingAdmission(IdentityProviderType type) {
        var fixture = fixture(type);
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        pull.setRepository(fixture.repository());
        pull.setNumber(21);
        pull.setTitle("A bounded change");
        pull.setBody("The description before the edit.");
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(fixture.author());
        pull.setHtmlUrl(fixture.repository().getHtmlUrl() + "/pull/21");
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now());
        pull.setHeadRefOid("c".repeat(40));
        pull.setBaseRefOid("d".repeat(40));
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        long pullId = pulls.saveAndFlush(pull).getId();
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().getId());
        var item = writer.upsert(
                new ItemRegistration(holder.workspaceId(), ScmItemEvents.PULL_REQUEST, pullId, holder.itemId(), null));
        var pinned = sources.pin(item, null);
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(PullRequestContentSource.CORE), "3.4.0", 3);

        var before = Instant.now();
        var captured = sources.capture(pinned, request);
        var after = Instant.now();
        var staged = sources.record(pinned, captured.files());

        // The pin retains only a version digest, and capture reads the words from the verified mirror.
        var basis = staged.path("basis");
        assertThat(basis.propertyNames())
                .contains("other_fields", "captured_at")
                .isSubsetOf("other_fields", "captured_at", "mirror_synced_at");
        assertThat(basis.path("other_fields").asString()).isEqualTo("CAPTURE");
        assertThat(Instant.parse(basis.path("captured_at").asString())).isBetween(before, after);
        assertThat(staged.path("body").asString()).isEqualTo("The description before the edit.");
        assertThat(staged.path("commit_sha").asString()).isEqualTo("c".repeat(40));

        var edited = pulls.findById(pullId).orElseThrow();
        edited.setBody("The description after the edit.");
        pulls.saveAndFlush(edited);
        assertThatThrownBy(() -> sources.capture(pinned, request))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
    }

    private UUID pendingCheck(ItemRef item, @Nullable UUID event) {
        var pending = dueChecks(item);
        assertThat(pending).hasSize(1);
        if (event != null) assertThat(pending).containsExactly(event);
        return pending.getFirst();
    }

    private List<UUID> dueChecks(ItemRef item) {
        return reviewOccasions
                .claimDue(Instant.now().plusSeconds(301), Instant.EPOCH, Instant.EPOCH, true, Integer.MAX_VALUE, 0)
                .stream()
                .filter(key -> key.getWorkspaceId() == item.workspaceId() && key.getItemId() == item.itemId())
                .map(ReviewOccasionRepository.DueEvent::getId)
                .toList();
    }

    private List<Map<String, @Nullable Object>> sourcePublications(ItemRef item) {
        return jdbc.queryForList(
                "SELECT id,status FROM event_publication WHERE event_type=? AND"
                        + " (serialized_event::jsonb->>'workspaceId')::bigint=? AND"
                        + " (serialized_event::jsonb->>'itemId')::bigint=?",
                ItemSourceObserved.class.getName(),
                item.workspaceId(),
                item.itemId());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRecordLinkedIssueUpdatesOnlyWhereBothRepositoriesAreMonitored(IdentityProviderType type) {
        var issueOwner = fixture(type);
        var pullOwner = fixture(type);
        var issue = progressIssue(issueOwner, 21, null);
        var pull = recordedPullRequest(pullOwner);
        var first = connectedWorkspace(type, issueOwner.provider().getServerUrl(), "first-" + UUID.randomUUID());
        var second = connectedWorkspace(type, issueOwner.provider().getServerUrl(), "second-" + UUID.randomUUID());
        for (var workspace : List.of(first, second)) {
            for (var repository : List.of(issueOwner.repository(), pullOwner.repository())) {
                monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                        workspace, repository.getNameWithOwner(), repository.getNativeId()));
            }
        }
        transactions.executeWithoutResult(ignored -> {
            var linked = issues.findById(issue.getId()).orElseThrow();
            var parent = pulls.findById(Objects.requireNonNull(pull.sourceId())).orElseThrow();
            parent.replaceClosingIssues(Set.of(linked));
            pulls.saveAndFlush(parent);
            publisher.publishEvent(new ScmDomainEvent.IssueUpdated(
                    ScmEventPayload.IssueData.from(linked), Set.of("title"), progressContext(issueOwner, type)));
        });

        assertThat(sourceQuery.closingPullRequests(
                        issueOwner.workspace().getId(),
                        WorkspaceTestFixtures.sourceId(issueOwner.workspace().getId()),
                        issue.getId()))
                .isEmpty();
        assertThat(sourceQuery.closingPullRequests(
                        pullOwner.workspace().getId(),
                        WorkspaceTestFixtures.sourceId(pullOwner.workspace().getId()),
                        issue.getId()))
                .isEmpty();
        assertThat(jdbc.queryForList(
                        """
                        SELECT e.workspace_id FROM item_event e
                        JOIN item i ON i.workspace_id=e.workspace_id AND i.id=e.item_id
                        WHERE i.kind=? AND i.source_id=? AND e.name=?
                        """,
                        Long.class,
                        ScmItemEvents.PULL_REQUEST.value(),
                        pull.sourceId(),
                        ScmItemEvents.PULL_REQUEST_LINKED_ISSUE_UPDATED.value()))
                .containsExactlyInAnyOrder(first.getId(), second.getId());
        assertThat(writer.findSource(
                        issueOwner.workspace().getId(),
                        ScmItemEvents.PULL_REQUEST.value(),
                        Objects.requireNonNull(pull.sourceId())))
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"GITHUB, false", "GITHUB, true", "GITLAB, false", "GITLAB, true"})
    void shouldEndTheResultsOfTheParentAndReviewOnlyRecentProgressWhenASyncFindsAClosedChild(
            IdentityProviderType type, boolean old) {
        var setup = progressFixture(type, 110);
        var item = setup.item();
        var at = Instant.now();
        var version = sources.pin(item, null).version();
        var current = resultData.result(setup.scenario(), ResultOutcome.MET, at, at, version.value());
        var child = issues.findById(setup.child().getId()).orElseThrow();
        child.setClosedAt(Instant.now().minus(Duration.ofHours(old ? 7 : 1)));
        child.setUpdatedAt(Instant.now().minus(Duration.ofHours(old ? 1 : 7)));
        issues.saveAndFlush(child);

        changeChildState(child.getId(), Issue.State.CLOSED, foundBySync(setup.fixture(), type), type);

        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT state = 'EXPIRED' FROM review_occasion WHERE workspace_id=? AND item_id=? AND"
                                        + " name=?",
                                Boolean.class,
                                item.workspaceId(),
                                item.itemId(),
                                ScmItemEvents.ISSUE_UPDATED.value()))
                .isEqualTo(old);
        var ended = results.findById(current.getId()).orElseThrow();
        assertThat(ended.getEndedAt()).isNotNull();
        assertThat(ended.getEndReason()).isEqualTo(ResultEndReason.WORK_CHANGED);
    }

    @ParameterizedTest
    @CsvSource({"GITHUB, false", "GITHUB, true", "GITLAB, false", "GITLAB, true"})
    void shouldMeasureALinkedIssueByItsOwnUpdateWhenASyncReportsIt(IdentityProviderType type, boolean old) {
        var fixture = fixture(type);
        var issue = progressIssue(fixture, 121, null);
        var pull = recordedPullRequest(fixture);
        transactions.executeWithoutResult(ignored -> {
            var linked = issues.findById(issue.getId()).orElseThrow();
            linked.setUpdatedAt(Instant.now().minus(Duration.ofHours(old ? 7 : 1)));
            var parent = pulls.findById(Objects.requireNonNull(pull.sourceId())).orElseThrow();
            parent.setUpdatedAt(Instant.now().minus(Duration.ofHours(old ? 1 : 7)));
            parent.replaceClosingIssues(Set.of(linked));
            pulls.saveAndFlush(parent);
            publisher.publishEvent(new ScmDomainEvent.IssueUpdated(
                    ScmEventPayload.IssueData.from(linked), Set.of("title"), foundBySync(fixture, type)));
        });

        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT state = 'EXPIRED' FROM review_occasion WHERE workspace_id=? AND item_id=? AND"
                                        + " name=?",
                                Boolean.class,
                                pull.workspaceId(),
                                pull.itemId(),
                                ScmItemEvents.PULL_REQUEST_LINKED_ISSUE_UPDATED.value()))
                .isEqualTo(old);
    }

    /** The parent's own update says the opposite each time, so it cannot give the answer. */
    @ParameterizedTest
    @CsvSource({"GITHUB, 1, true", "GITLAB, 1, true", "GITHUB, 7, false", "GITLAB, 7, false"})
    void shouldMeasureSubIssueProgressOnlyByTheTimeOfItsReaderWhenASyncReportsIt(
            IdentityProviderType type, int parentUpdatedHoursAgo, boolean expired) {
        var setup = progressFixture(type, 130);
        transactions.executeWithoutResult(ignored -> {
            var parent = issues.findById(Objects.requireNonNull(setup.item().sourceId()))
                    .orElseThrow();
            parent.setUpdatedAt(Instant.now().minus(Duration.ofHours(parentUpdatedHoursAgo)));
            issues.saveAndFlush(parent);
            publisher.publishEvent(new ScmDomainEvent.IssueUpdated(
                    ScmEventPayload.IssueData.from(parent),
                    Set.of(ScmItemEvents.ISSUE_PROGRESS_FIELD),
                    expired ? null : Instant.now(),
                    foundBySync(setup.fixture(), type)));
        });

        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT state = 'EXPIRED' FROM review_occasion WHERE workspace_id=? AND item_id=? AND"
                                        + " name=?",
                                Boolean.class,
                                setup.item().workspaceId(),
                                setup.item().itemId(),
                                ScmItemEvents.ISSUE_UPDATED.value()))
                .isEqualTo(expired);
    }

    private static EventContext foundBySync(Fixture fixture, IdentityProviderType type) {
        return EventContext.forSync(fixture.workspace().getId(), null, type, Instant.now());
    }

    private ProgressFixture progressFixture(IdentityProviderType type, int number) {
        var fixture = fixture(type);
        var parent = progressIssue(fixture, number, null);
        var child = progressIssue(fixture, number + 1, parent);
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().getId());
        var item = writer.upsert(new ItemRegistration(
                fixture.workspace().getId(), ScmItemEvents.ISSUE, parent.getId(), holder.itemId(), null));
        return new ProgressFixture(fixture, child, item, parentScenario(fixture, item));
    }

    private record ProgressFixture(
            Fixture fixture, Issue child, ItemRef item, ReviewIntegrationData.Scenario scenario) {}

    private EventContext progressContext(Fixture fixture, IdentityProviderType type) {
        return new EventContext(
                UUID.randomUUID(),
                Instant.now(),
                fixture.workspace().getId(),
                null,
                DataSource.WEBHOOK,
                "updated",
                UUID.randomUUID().toString(),
                type,
                fixture.author().getId());
    }

    private void changeChildState(long childId, Issue.State state, EventContext context, IdentityProviderType type) {
        transactions.executeWithoutResult(ignored -> {
            var child = issues.findById(childId).orElseThrow();
            child.setState(state);
            issues.saveAndFlush(child);
            if (type == IdentityProviderType.GITHUB) subIssues.invalidateParentCompletionOf(childId);
            publisher.publishEvent(
                    state == Issue.State.CLOSED
                            ? new ScmDomainEvent.IssueClosed(
                                    ScmEventPayload.IssueData.from(child), "completed", context)
                            : new ScmDomainEvent.IssueReopened(ScmEventPayload.IssueData.from(child), context));
        });
    }

    private Issue progressIssue(Fixture fixture, int number, @Nullable Issue parent) {
        var issue = new Issue();
        issue.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        issue.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        issue.setRepository(fixture.repository());
        issue.setNumber(number);
        issue.setTitle("Tracked work " + number);
        issue.setBody("The requested work.");
        issue.setState(Issue.State.OPEN);
        issue.setAuthor(fixture.author());
        issue.setHtmlUrl(fixture.repository().getHtmlUrl() + "/issues/" + number);
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        issue.setParentIssue(parent);
        return issues.saveAndFlush(issue);
    }

    @Autowired
    private ProductReferenceQuery productReferences;

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNameRegisteredWorkByItsProvidersLabelOnlyInsideItsOwnWorkspace(IdentityProviderType type) {
        var fixture = fixture(type);
        var elsewhere = fixture(type);
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        pull.setRepository(fixture.repository());
        pull.setNumber(21);
        pull.setTitle("Explain the change");
        pull.setBody("Why this change is needed.");
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(fixture.author());
        pull.setHtmlUrl(fixture.repository().getHtmlUrl()
                + (type == IdentityProviderType.GITHUB ? "/pull/21" : "/-/merge_requests/21"));
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now().truncatedTo(ChronoUnit.MICROS));
        pull.setHeadRefOid("a".repeat(40));
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        long pullId = pulls.saveAndFlush(pull).getId();
        long workspaceId = fixture.workspace().getId();
        var holder = importRepository(workspaceId, fixture.repository().getId());
        var item = writer.upsert(
                new ItemRegistration(workspaceId, ScmItemEvents.PULL_REQUEST, pullId, holder.itemId(), null));

        confirmPublic(workspaceId);
        var preview = Objects.requireNonNull(
                references.preview(workspaceId, 73L, List.of(item)).get(item.itemId()));
        assertThat(preview.revision()).isEqualTo(pull.getHeadRefOid());
        assertThat(preview.lastActivityAt()).isEqualTo(pull.getUpdatedAt());
        var reader =
                Jwt.withTokenValue("member").header("alg", "none").subject("73").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(reader));
        try {
            var refs = productReferences.items(workspaceId, List.of(item.itemId(), holder.itemId()));
            var current = Objects.requireNonNull(refs.get(item.itemId()));
            var named = (ProviderReference.Visible) current.reference();
            var repositoryReference = (ProviderReference.Visible)
                    Objects.requireNonNull(refs.get(holder.itemId())).reference();
            assertThat(repositoryReference.kind()).isEqualTo("scm.repository");
            assertThat(repositoryReference.path())
                    .isEqualTo(fixture.repository().getNameWithOwner());
            assertThat(repositoryReference.url()).isEqualTo(fixture.repository().getHtmlUrl());
            assertThat(named.nativeLabel()).isEqualTo(type == IdentityProviderType.GITHUB ? "#21" : "!21");
            assertThat(named.title()).isEqualTo("Explain the change");
            assertThat(named.url()).isEqualTo(pull.getHtmlUrl());
            assertThat(named.place()).isEqualTo(repositoryReference.asPlace());
            assertThat(named.origin().provider()).isEqualTo(type.name());
            assertThat(current.removedAt()).isNull();

            // Another workspace learns nothing about this one's work, not even that it exists.
            assertThat(productReferences.items(elsewhere.workspace().getId(), List.of(item.itemId(), holder.itemId())))
                    .isEmpty();

            // A removed index entry alone proves no deletion on the tool.
            jdbc.update(
                    "UPDATE item SET removed_at=? WHERE workspace_id=? AND id=?",
                    Timestamp.from(Instant.now()),
                    workspaceId,
                    item.itemId());
            var removed = Objects.requireNonNull(
                    productReferences.items(workspaceId, List.of(item.itemId())).get(item.itemId()));
            assertThat(removed.reference()).isEqualTo(ProviderReference.UNAVAILABLE);
            assertThat(removed.removedAt()).isNotNull();
            // A practice start then names why it cannot read the removed work's sources.
            assertThat(productItems
                            .read(item, Set.of(LinkedWorkItemContentSource.KIND), null, null)
                            .unreadReason())
                    .isEqualTo("ITEM_NOT_VISIBLE");

            long unavailableId = Objects.requireNonNull(jdbc.queryForObject(
                    "INSERT INTO item(workspace_id,kind,source_id,parent_id,created_at,connection_id,source_tool)"
                            + " SELECT workspace_id,'scm.pull_request',?,id,?,connection_id,source_tool FROM item"
                            + " WHERE workspace_id=? AND id=? RETURNING id",
                    Long.class,
                    Long.MAX_VALUE,
                    Timestamp.from(Instant.now()),
                    workspaceId,
                    holder.itemId()));
            var unavailable = Objects.requireNonNull(
                    productReferences.items(workspaceId, List.of(unavailableId)).get(unavailableId));
            assertThat(unavailable.reference()).isEqualTo(ProviderReference.UNAVAILABLE);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /**
     * Freshness at a practice's start compares what its capture read with what the work holds now. A pull request that
     * did not change since fingerprints the same for every record source, also when the discussion sync finished in
     * between and when an event review reads its retained occasion, and a remark that arrived since changes only its
     * own source.
     */
    @ParameterizedTest
    @CsvSource({
        "GITHUB,false,false",
        "GITHUB,true,false",
        "GITLAB,false,false",
        "GITLAB,true,false",
        "GITHUB,false,true",
        "GITLAB,true,true"
    })
    void shouldFingerprintAnUnchangedPullRequestAtStartAsItsCaptureDid(
            IdentityProviderType type, boolean syncFinishedAfterCapture, boolean eventReview) {
        var fixture = fixture(type);
        var issue = new Issue();
        issue.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        issue.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        issue.setRepository(fixture.repository());
        issue.setNumber(31);
        issue.setTitle("A linked issue");
        issue.setBody("What the change resolves.");
        issue.setState(Issue.State.OPEN);
        issue.setAuthor(fixture.author());
        issue.setHtmlUrl(fixture.repository().getHtmlUrl() + "/issues/31");
        issue.setCreatedAt(Instant.parse("2026-10-01T09:00:00Z"));
        issue.setUpdatedAt(Instant.parse("2026-10-01T09:00:00Z"));
        issue = issues.saveAndFlush(issue);
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        pull.setRepository(fixture.repository());
        pull.setNumber(32);
        pull.setTitle("A quiet change");
        pull.setBody("Nothing happens on this pull request after its review starts.");
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(fixture.author());
        pull.setHtmlUrl(fixture.repository().getHtmlUrl() + "/pull/32");
        pull.setCreatedAt(Instant.parse("2026-10-01T10:00:00Z"));
        pull.setUpdatedAt(Instant.parse("2026-10-01T10:00:00Z"));
        pull.setHeadRefOid("e".repeat(40));
        pull.setBaseRefOid("f".repeat(40));
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        pull.replaceClosingIssues(Set.of(issue));
        pull = pulls.saveAndFlush(pull);
        jdbc.update(
                """
                INSERT INTO issue_comment(native_id,provider_id,issue_id,body,html_url,author_association,created_at,author_id)
                VALUES (?,?,?,'A general remark','https://example.test/comment/general','MEMBER',?,?)
                """,
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                fixture.provider().getId(),
                pull.getId(),
                Timestamp.from(Instant.parse("2026-10-01T11:00:00Z")),
                fixture.author().getId());
        ItemRef holder = importRepository(
                fixture.workspace().getId(), fixture.repository().getId());
        ItemRef pullRef = writer.upsert(new ItemRegistration(
                holder.workspaceId(), ScmItemEvents.PULL_REQUEST, pull.getId(), holder.itemId(), null));
        Set<SourceKind> kinds = Set.of(
                PullRequestContentSource.CORE,
                PullRequestContentSource.COMMENTS,
                PullRequestContentSource.CHECKS,
                GeneralReviewCommentContentSource.KIND,
                ReviewThreadContentSource.KIND,
                LinkedWorkItemContentSource.KIND);
        // A review can start while the discussion sync still runs: the mirror has not read the whole discussion yet.
        if (syncFinishedAfterCapture)
            jdbc.update("UPDATE issue SET discussion_read_whole=FALSE WHERE id=?", pull.getId());
        var snapshot = sources.pin(pullRef, null);
        // An event review captures the occasion that its event retained; a requested review reads the work as stored.
        UUID occasion = eventReview
                ? transactions.execute(status -> writer.record(new ItemEventInput(
                        pullRef.workspaceId(),
                        pullRef.itemId(),
                        ScmItemEvents.PULL_REQUEST_SYNCHRONIZED,
                        snapshot.version().value(),
                        null,
                        Instant.parse("2026-10-01T11:30:00Z"),
                        FoundBy.WEBHOOK,
                        null,
                        null,
                        Objects.requireNonNull(sources.retain(pullRef, snapshot.version(), FoundBy.WEBHOOK)))))
                : null;

        try (var evidence = contexts.prepare(
                snapshot,
                new CaptureRequest(
                        UUID.randomUUID(), UUID.randomUUID(), 0, kinds, "3.4.0", 3, null, kinds, occasion))) {
            var captured = CapturedSourceFingerprints.of(mapper, evidence);
            assertThat(captured).isNotEmpty();
            // The sync then finishes without finding anything new: the work itself did not change.
            if (syncFinishedAfterCapture)
                jdbc.update("UPDATE issue SET discussion_read_whole=TRUE WHERE id=?", pull.getId());
            var current = fingerprints.fingerprints(
                    pullRef,
                    captured.keySet().stream().map(SourceKind::new).collect(Collectors.toSet()),
                    occasion,
                    mapper);
            assertThat(current.entrySet().stream()
                            .collect(Collectors.toMap(entry -> entry.getKey().value(), Map.Entry::getValue)))
                    .isEqualTo(captured);
            var facts = mapper.createObjectNode();
            facts.set(ReviewCaptureDecision.SOURCE_FINGERPRINTS, mapper.valueToTree(captured));
            var unchanged = freshness.check(pullRef.workspaceId(), pullRef.itemId(), occasion, null, facts);
            assertThat(unchanged.currentness()).isEqualTo(Currentness.CURRENT);
            assertThat(unchanged.changed()).isEmpty();

            // A remark arrives after the capture: the practice must not start on what it no longer shows.
            jdbc.update(
                    """
                    INSERT INTO issue_comment(native_id,provider_id,issue_id,body,html_url,author_association,created_at,author_id)
                    VALUES (?,?,?,'A later remark','https://example.test/comment/later','MEMBER',?,?)
                    """,
                    ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                    fixture.provider().getId(),
                    pull.getId(),
                    Timestamp.from(Instant.parse("2026-10-01T12:00:00Z")),
                    fixture.author().getId());
            var changed = freshness.check(pullRef.workspaceId(), pullRef.itemId(), occasion, null, facts);
            assertThat(changed.currentness()).isEqualTo(Currentness.STALE);
            assertThat(changed.changed()).containsExactly(GeneralReviewCommentContentSource.KIND.value());
        }
    }

    /**
     * A read of a pull request's record sources reads each source alone, but checks the pin once for all of them: more
     * sources add only what each source reads, never another check of the work and its repository.
     */
    @Test
    void shouldCheckThePinOnceWhenAPullRequestsRecordSourcesAreRead() {
        var pullRef = recordedPullRequest(fixture(IdentityProviderType.GITHUB));
        Set<SourceKind> all = Set.of(
                PullRequestContentSource.CORE,
                PullRequestContentSource.COMMENTS,
                PullRequestContentSource.CHECKS,
                GeneralReviewCommentContentSource.KIND,
                ReviewThreadContentSource.KIND);

        var one = reads.measure(
                () -> fingerprints.fingerprints(pullRef, Set.of(PullRequestContentSource.CORE), null, mapper));
        long started = System.nanoTime();
        var five = reads.measure(() -> fingerprints.fingerprints(pullRef, all, null, mapper));
        var elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(one.value()).containsKey(PullRequestContentSource.CORE);
        assertThat(five.value())
                .containsEntry(PullRequestContentSource.CORE, one.value().get(PullRequestContentSource.CORE));
        assertThat(itemChecks(five.sql())).isPositive().isEqualTo(itemChecks(one.sql()));
        assertThat(elapsed).isLessThan(Duration.ofSeconds(5));
    }

    /**
     * In one read-only snapshot, as a page read runs ({@code PageReadSnapshot}), a fingerprint read pins the work once:
     * the capture's check of the pin reads the same rows, so it reads the item no more. Outside one, the check reads
     * again, because the work can change between the pin and the capture.
     */
    @Test
    void shouldPinAPullRequestOnceWhenItsRecordSourcesAreReadInOneSnapshot() {
        var pullRef = recordedPullRequest(fixture(IdentityProviderType.GITHUB));
        var snapshot = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        // measure() reads in a READ COMMITTED transaction of its own; a page read's snapshot starts its own.
        snapshot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Set<SourceKind> core = Set.of(PullRequestContentSource.CORE);

        var outside = reads.measure(() -> fingerprints.fingerprints(pullRef, core, null, mapper));
        var inside = reads.measure(() -> Objects.requireNonNull(
                snapshot.execute(status -> fingerprints.fingerprints(pullRef, core, null, mapper))));

        assertThat(inside.value()).isEqualTo(outside.value());
        // The pin and the capture's check of it run the same pin, so outside a snapshot they read the item alike.
        assertThat(itemChecks(outside.sql())).isPositive().isEven();
        assertThat(itemChecks(inside.sql()))
                .as("item checks in one snapshot, %s", inside.sql())
                .isEqualTo(itemChecks(outside.sql()) / 2);
    }

    private static long itemChecks(List<String> sql) {
        return sql.stream()
                .filter(statement -> statement.contains(" from item i1_0 where i1_0.id=? and i1_0.workspace_id=?"))
                .count();
    }

    /**
     * A page read is one read-only snapshot ({@code PageReadSnapshot}), in which every row reads as of one moment. The
     * record sources of a pull request each authorize its repository, and in one snapshot every answer comes from the
     * same rows, so the repository is authorized once: five sources load the pull request as often as one does.
     */
    @Test
    void shouldAuthorizeAPullRequestsRepositoryOnceWhenItsRecordSourcesAreReadInOneSnapshot() {
        var pullRef = recordedPullRequest(fixture(IdentityProviderType.GITHUB));
        Set<SourceKind> all = Set.of(
                PullRequestContentSource.CORE,
                PullRequestContentSource.COMMENTS,
                PullRequestContentSource.CHECKS,
                GeneralReviewCommentContentSource.KIND,
                ReviewThreadContentSource.KIND);
        var snapshot = inOneSnapshot();

        var one = reads.measure(() -> Objects.requireNonNull(snapshot.execute(
                status -> fingerprints.fingerprints(pullRef, Set.of(PullRequestContentSource.CORE), null, mapper))));
        var five = reads.measure(() -> Objects.requireNonNull(
                snapshot.execute(status -> fingerprints.fingerprints(pullRef, all, null, mapper))));

        assertThat(five.value()).containsKey(PullRequestContentSource.CORE);
        assertThat(pullRequestLookups(five.sql()))
                .as("pull request lookups of five sources in one snapshot, %s", five.sql())
                .isPositive()
                .isEqualTo(pullRequestLookups(one.sql()));
    }

    /**
     * A read-only REPEATABLE READ transaction, as a page read runs ({@code PageReadSnapshot}). A page read's service
     * method starts the request's transaction. measure() reads in a READ COMMITTED transaction of its own, so this one
     * starts its own too: a transaction that joins another keeps the other's isolation.
     */
    private TransactionTemplate inOneSnapshot() {
        var snapshot = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return snapshot;
    }

    /**
     * In one snapshot, the record sources of a pull request decide each contributor's consent once: every source
     * names the same author, and each decision would read the same rows. Each source still records its own copy.
     */
    @Test
    void shouldDecideEachContributorOnceWhenItsRecordSourcesAreReadInOneSnapshot() {
        var pullRef = recordedPullRequest(fixture(IdentityProviderType.GITHUB));
        Set<SourceKind> all = Set.of(
                PullRequestContentSource.CORE,
                PullRequestContentSource.COMMENTS,
                PullRequestContentSource.CHECKS,
                GeneralReviewCommentContentSource.KIND,
                ReviewThreadContentSource.KIND);
        var snapshot = inOneSnapshot();

        var one = reads.measure(() -> Objects.requireNonNull(snapshot.execute(
                status -> fingerprints.fingerprints(pullRef, Set.of(PullRequestContentSource.CORE), null, mapper))));
        var five = reads.measure(() -> Objects.requireNonNull(
                snapshot.execute(status -> fingerprints.fingerprints(pullRef, all, null, mapper))));

        assertThat(five.value()).containsKey(PullRequestContentSource.CORE);
        assertThat(accountLookups(five.sql()))
                .as("account lookups of five sources in one snapshot, %s", five.sql())
                .isPositive()
                .isEqualTo(accountLookups(one.sql()));
    }

    /** The account of a provider identity, which every consent decision reads. */
    private static long accountLookups(List<String> sql) {
        return sql.stream()
                .filter(statement -> statement.contains("FROM identity WHERE provider_id=? AND provider_user_key=?"))
                .count();
    }

    /** The pull request with its author, repository and provider, which repository authorization reads first. */
    private static long pullRequestLookups(List<String> sql) {
        return sql.stream()
                .filter(statement -> statement.startsWith("select pr1_0.id,a1_0.id,")
                        && statement.contains("left join repository r1_0")
                        && statement.contains("pr1_0.id=?"))
                .count();
    }

    /**
     * In one read-only snapshot a second pin of the same work compares the version it asks for on every call: a pin
     * kept from the first call never answers for a version the work does not have.
     */
    @Test
    void shouldRefuseAnotherVersionWhenAPullRequestIsPinnedAgainInOneSnapshot() {
        var pullRef = recordedPullRequest(fixture(IdentityProviderType.GITHUB));
        var snapshot = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);

        snapshot.executeWithoutResult(status -> {
            var current = sources.pin(pullRef, null);
            assertThat(sources.pin(pullRef, current.version()).version()).isEqualTo(current.version());
            var other = new ItemVersion("0".repeat(64), current.version().baseVersion());
            assertThatThrownBy(() -> sources.pin(pullRef, other))
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseAThreadOnlyCaptureOfAnApprovalEvenWithoutItsMirrorRow(boolean removeReview) throws Exception {
        var fixture = fixture(IdentityProviderType.GITLAB);
        var item = recordedPullRequest(fixture);
        var pull = pulls.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
        var approver = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Integer.MAX_VALUE),
                "thread-approver-" + UUID.randomUUID(),
                fixture.provider()));
        var approval = new PullRequestReview();
        approval.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        approval.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        approval.setPullRequest(pull);
        approval.setAuthor(approver);
        approval.setState(PullRequestReview.State.APPROVED);
        approval.setHtmlUrl(pull.getHtmlUrl() + "#approvals");
        var saved = reviews.saveAndFlush(approval);
        var work = practiceModel.work(
                fixture.workspace(),
                "review-thread-" + UUID.randomUUID(),
                "chat.thread",
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        var job = work.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job = RuntimeJobTestData.save(transactions, jdbc, jobs, job);
        var request = new CaptureRequest(
                job.getId(), job.getRunId(), job.getAttempt(), Set.of(ReviewThreadContentSource.KIND), "3.4.0", 3);
        evidenceFiles.beginPersonCapture(job);
        var capturedPath = "context/review_threads.json";
        Path file;
        try {
            var captured = sources.capture(sources.pin(item, null), request);
            try (var inputs = evidenceFiles.prepare(job, new PreparedEvidence(captured.files(), null), null)) {
                file = Objects.requireNonNull(inputs.filesOnDisk().get(capturedPath));
                var evidence = mapper.readTree(Files.readAllBytes(file));
                assertThat(evidence.path("reviewDecisions")
                                .path(0)
                                .path("nativeId")
                                .asLong())
                        .isEqualTo(saved.getNativeId());
                assertThat(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM person_evidence_copy c,
                        jsonb_array_elements(c.payload->'identities') p
                        WHERE c.job_id=? AND p->>'subject'=?)
                    """, Boolean.class, job.getId(), Long.toString(approver.getNativeId())))
                        .isTrue();
            }
        } finally {
            evidenceFiles.abortPersonCapture(job);
        }
        assertThat(file).exists();

        if (removeReview) reviews.deleteById(Objects.requireNonNull(saved.getId()));
        erase(fixture, approver);
        evidenceCopies.removeErasedFolders();

        assertThat(jdbc.queryForObject(
                        "SELECT state FROM person_evidence_copy WHERE job_id=?", String.class, job.getId()))
                .isEqualTo("ERASED");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_attempt_input WHERE job_id=?", Long.class, job.getId()))
                .isZero();
        assertThat(file).doesNotExist();
        var refreshed = sources.capture(sources.pin(item, null), request);
        assertThat(mapper.readTree(Objects.requireNonNull(refreshed.files().get(capturedPath)))
                        .path("reviewDecisions")
                        .isEmpty())
                .isTrue();
    }

    /**
     * The database takes an erased author off the stored work (#6208), so no contributor is left to refuse it. The mark
     * on the work must refuse it instead, for each read and for a capture. Work of another person stays readable.
     */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldReadAndCaptureNoWorkThatArrivesAfterItsAuthorsErasure(IdentityProviderType type) {
        var fixture = fixture(type);
        long workspaceId = fixture.workspace().getId();
        var colleague = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Integer.MAX_VALUE),
                "colleague-" + UUID.randomUUID(),
                fixture.provider()));
        databaseTestUtils.erase(
                Objects.requireNonNull(fixture.provider().getId()),
                Long.toString(fixture.author().getNativeId()),
                "");

        var pull = recordedPullRequest(fixture);
        var issue = writer.upsert(new ItemRegistration(
                workspaceId,
                ScmItemEvents.ISSUE,
                progressIssue(fixture, 42, null).getId(),
                pull.parentId(),
                null));
        var byColleague = new Fixture(fixture.workspace(), fixture.provider(), fixture.repository(), colleague);
        var colleaguesPull = recordedPullRequest(byColleague, 44);
        var erased = new LinkedHashMap<ItemRef, SourceKind>();
        erased.put(issue, IssueContentSource.CORE);
        erased.put(pull, PullRequestContentSource.CORE);
        erased.put(recordedReview(byColleague, pull), PullRequestContentSource.CORE);
        // A GitLab review of an erased reviewer is refused at its insert.
        if (type == IdentityProviderType.GITHUB)
            erased.put(recordedReview(fixture, colleaguesPull), PullRequestContentSource.CORE);
        var readable = Map.of(
                writer.upsert(new ItemRegistration(
                        workspaceId,
                        ScmItemEvents.ISSUE,
                        progressIssue(byColleague, 43, null).getId(),
                        pull.parentId(),
                        null)),
                IssueContentSource.CORE,
                colleaguesPull,
                PullRequestContentSource.CORE);

        assertThat(jdbc.queryForList(
                        "SELECT author_id IS NULL AND authored_text_erased FROM issue WHERE id IN (?,?)",
                        Boolean.class,
                        pull.sourceId(),
                        issue.sourceId()))
                .containsExactly(true, true);
        var refs = Stream.concat(erased.keySet().stream(), readable.keySet().stream())
                .toList();
        var purpose = SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
        SoftAssertions.assertSoftly(softly -> {
            for (var audience : SourceReadAudience.values()) {
                var batch = Objects.requireNonNull(transactions.execute(
                        status -> sourceAccess.prepareChecks(refs, purpose, audience).entrySet().stream()
                                .collect(Collectors.toMap(
                                        Map.Entry::getKey,
                                        entry -> entry.getValue().getAsBoolean()))));
                for (var ref : refs) {
                    softly.assertThat(sourceAccess.permits(ref, purpose, audience))
                            .as("single read of %s for %s", ref.kind(), audience)
                            .isEqualTo(readable.containsKey(ref));
                    softly.assertThat(batch)
                            .as("batch read of %s for %s", ref.kind(), audience)
                            .containsEntry(ref, readable.containsKey(ref));
                }
            }
            erased.forEach((ref, source) -> softly.assertThatThrownBy(() -> sources.capture(
                            sources.pin(ref, null),
                            new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(source), "3.4.0", 3)))
                    .as("capture of %s", ref.kind())
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            refusal -> assertThat(refusal.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD)));
        });
        readable.forEach((ref, source) -> assertThatCode(() -> sources.capture(
                        sources.pin(ref, null),
                        new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(source), "3.4.0", 3)))
                .as("capture of the colleague's %s", ref.kind())
                .doesNotThrowAnyException());
    }

    private ItemRef recordedReview(Fixture reviewer, ItemRef pull) {
        var review = new PullRequestReview();
        review.setProviderId(Objects.requireNonNull(reviewer.provider().getId()));
        review.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        review.setPullRequest(
                pulls.findById(Objects.requireNonNull(pull.sourceId())).orElseThrow());
        review.setAuthor(reviewer.author());
        review.setBody("A remark on the change");
        review.setState(PullRequestReview.State.COMMENTED);
        review.setCommitId("e".repeat(40));
        review.setSubmittedAt(Instant.parse("2026-10-02T10:00:00Z"));
        review.setHtmlUrl(reviewer.repository().getHtmlUrl() + "/pull/review");
        return writer.upsert(new ItemRegistration(
                pull.workspaceId(),
                ScmItemEvents.PULL_REQUEST_REVIEW,
                reviews.saveAndFlush(review).getId(),
                pull.itemId(),
                null));
    }

    /**
     * A review that reads the repository's tree names the people on the work. The repository holds the commits of many
     * others, whose words the review does not copy. A receipt that named them too would let the erasure of one past
     * committer delete what other developers were told.
     */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNameOnlyThePeopleOnTheWorkWhenAReviewReadsTheRepositoryTree(IdentityProviderType type) {
        var fixture = fixture(type);
        var item = recordedPullRequest(fixture);
        long pull = Objects.requireNonNull(item.sourceId());
        var committer = person(fixture, "committer");
        var commenter = person(fixture, "commenter");
        var onTheWork = commit(fixture, "a", committer, null);
        jdbc.update("INSERT INTO commit_pull_request(commit_id,pull_request_id) VALUES (?,?)", onTheWork.getId(), pull);
        jdbc.update(
                """
                INSERT INTO issue_comment(native_id,provider_id,issue_id,body,html_url,author_association,created_at,author_id)
                VALUES (?,?,?,'A remark','https://example.test/comment/tree','MEMBER',now(),?)
                """,
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                fixture.provider().getId(),
                pull,
                commenter.getId());
        var earlier = commit(fixture, "b", person(fixture, "past-author"), person(fixture, "past-committer"));
        jdbc.update(
                "INSERT INTO commit_contributor(commit_id,user_id,role,name,email,ordinal) VALUES (?,?,?,?,?,1)",
                earlier.getId(),
                person(fixture, "past-co-author").getId(),
                "CO_AUTHOR",
                "Past co-author",
                "past-co-author@example.test");
        var work = practiceModel.work(
                fixture.workspace(),
                "tree-" + UUID.randomUUID(),
                "chat.thread",
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        var job = work.job();
        ReviewJobFixtures.withStatus(job, ReviewJobStatus.RUNNING);
        job = RuntimeJobTestData.save(transactions, jdbc, jobs, job);
        var request = new CaptureRequest(
                job.getId(),
                job.getRunId(),
                job.getAttempt(),
                Set.of(
                        PullRequestContentSource.CORE,
                        GeneralReviewCommentContentSource.KIND,
                        ReviewThreadContentSource.KIND,
                        RepositoryTreeContentSource.KIND),
                "3.4.0",
                3);

        evidenceFiles.beginPersonCapture(job);
        try {
            var captured = sources.capture(sources.pin(item, null), request);
            evidenceFiles
                    .prepare(job, new PreparedEvidence(captured.files(), null), null)
                    .close();
        } finally {
            evidenceFiles.abortPersonCapture(job);
        }

        assertThat(jdbc.queryForList("""
            SELECT p->>'subject' FROM person_evidence_copy c, jsonb_array_elements(c.payload->'identities') p
            WHERE c.job_id=? AND c.state='READY'
            """, String.class, job.getId()))
                .containsExactlyInAnyOrder(
                        Long.toString(fixture.author().getNativeId()),
                        Long.toString(committer.getNativeId()),
                        Long.toString(commenter.getNativeId()));
    }

    /** A person can be linked on the commit or on its contributor row. The same commit in a fork has its own links. */
    @Test
    void shouldReadWhomTheCommitsOfARepositoryLinkToTheirAddresses() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        String address = UUID.randomUUID() + "@example.com";
        var author = person(fixture, "author");
        var committer = person(fixture, "committer");
        var coAuthor = person(fixture, "co-author");
        var commit = commit(fixture, "7", author, committer);
        commit.setAuthorEmail("Author-" + address);
        commit.setCommitterEmail("Committer-" + address);
        commits.saveAndFlush(commit);
        contributors.upsertContributor(commit.getId(), coAuthor.getId(), "CO_AUTHOR", "C", "Co-" + address, 1);
        contributors.upsertContributor(commit.getId(), null, "CO_AUTHOR", "D", "unlinked-" + address, 2);
        var fork = fixture(IdentityProviderType.GITHUB);
        var elsewhere = commit(fork, "7", person(fork, "other"), null);
        elsewhere.setAuthorEmail("author-" + address);
        commits.saveAndFlush(elsewhere);

        assertThat(contributorQueries.commitLinks(fixture.repository().getId(), new String[] {commit.getSha()}))
                .extracting(AddressLink::getSha, AddressLink::getAddress, AddressLink::getUserId)
                .containsExactlyInAnyOrder(
                        tuple(commit.getSha(), "author-" + address, author.getId()),
                        tuple(commit.getSha(), "committer-" + address, committer.getId()),
                        tuple(commit.getSha(), "co-" + address, coAuthor.getId()));
    }

    @Test
    void shouldNameEachUnlinkedCoAuthorOfARepositoryOnceWithTheirNewestCommit() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var author = person(fixture, "author");
        String unlinked = UUID.randomUUID() + "@example.com";
        String linked = UUID.randomUUID() + "@example.com";
        var older = commit(fixture, "7", author, null);
        var newer = commit(fixture, "8", author, null);
        for (var commit : List.of(older, newer))
            contributors.upsertContributor(commit.getId(), null, "CO_AUTHOR", "C", unlinked, 1);
        contributors.upsertContributor(newer.getId(), author.getId(), "CO_AUTHOR", "D", linked, 2);
        contributors.upsertContributor(newer.getId(), null, "AUTHOR", "E", UUID.randomUUID() + "@example.com", 0);
        var elsewhere = fixture(IdentityProviderType.GITHUB);
        contributors.upsertContributor(
                commit(elsewhere, "9", author, null).getId(), null, "CO_AUTHOR", "C", unlinked, 1);

        assertThat(contributors.findUnlinkedCoAuthors(fixture.repository().getId()))
                .containsExactly(new CommitContributorRepository.UnlinkedCoAuthor(unlinked, newer.getSha()));
    }

    @Test
    void shouldFindTheMergeRequestsWhoseCommitsNeedAnAuthor() {
        var fixture = fixture(IdentityProviderType.GITLAB);
        long repositoryId = fixture.repository().getId();
        long pullId = Objects.requireNonNull(recordedPullRequest(fixture, 41).sourceId());
        recordedPullRequest(fixture, 42);
        var updated = Instant.parse("2026-10-01T10:00:00Z");
        var later = updated.plusSeconds(1);
        jdbc.update("UPDATE issue SET commits = 1 WHERE id = ?", pullId);
        // A commit that no row links yet: nobody asked for its author.
        assertThat(commits.findMergeRequestsWithUnlinkedAuthors(repositoryId, later, later))
                .containsExactly("41");

        var head = commit(fixture, "c", person(fixture, "author"), null);
        jdbc.update("INSERT INTO commit_pull_request(commit_id,pull_request_id) VALUES (?,?)", head.getId(), pullId);
        assertThat(commits.findMergeRequestsWithUnlinkedAuthors(repositoryId, updated, later))
                .isEmpty();

        // After a force push the link to the replaced commit stays, and the new head has none.
        var pushed = commit(fixture, "a", person(fixture, "second"), null);
        jdbc.update("UPDATE git_commit SET author_id = NULL WHERE id = ?", pushed.getId());
        jdbc.update("UPDATE issue SET head_ref_oid = ? WHERE id = ?", pushed.getSha(), pullId);
        assertThat(commits.findMergeRequestsWithUnlinkedAuthors(repositoryId, updated, later))
                .containsExactly("41");
        jdbc.update("UPDATE issue SET head_ref_oid = ? WHERE id = ?", head.getSha(), pullId);

        jdbc.update("UPDATE git_commit SET author_id = NULL WHERE id = ?", head.getId());
        assertThat(commits.findMergeRequestsWithUnlinkedAuthors(repositoryId, updated, updated))
                .isEmpty();
        assertThat(commits.findMergeRequestsWithUnlinkedAuthors(repositoryId, later, later))
                .containsExactly("41");
        jdbc.update("UPDATE issue SET state = 'CLOSED' WHERE id = ?", pullId);
        assertThat(commits.findMergeRequestsWithUnlinkedAuthors(repositoryId, updated, later))
                .containsExactly("41");
        assertThat(commits.findMergeRequestsWithUnlinkedAuthors(repositoryId, later, later))
                .isEmpty();
        jdbc.update("UPDATE issue SET state = 'OPEN', deleted_at = now() WHERE id = ?", pullId);
        assertThat(commits.findMergeRequestsWithUnlinkedAuthors(repositoryId, later, later))
                .isEmpty();
    }

    @Test
    void shouldFindEachOwnerOfAnAddressOnItsProviderOnly() {
        String address = UUID.randomUUID() + "@example.com";
        var fixture = fixture(IdentityProviderType.GITHUB);
        var author = person(fixture, "author");
        var committer = person(fixture, "committer");
        var coAuthor = person(fixture, "co-author");
        var profile = person(fixture, "profile");
        var commit = commit(fixture, "7", author, committer);
        commit.setAuthorEmail("Owned-" + address);
        commit.setCommitterEmail("Owned-" + address);
        commits.saveAndFlush(commit);
        contributors.upsertContributor(commit.getId(), coAuthor.getId(), "CO_AUTHOR", "C", "Owned-" + address, 1);
        profile.setEmail("Owned-" + address);
        users.saveAndFlush(profile);
        var elsewhere = fixture(IdentityProviderType.GITLAB);
        var stranger = person(elsewhere, "stranger");
        stranger.setEmail("owned-" + address);
        users.saveAndFlush(stranger);
        var foreign = commit(elsewhere, "7", stranger, null);
        foreign.setAuthorEmail("owned-" + address);
        commits.saveAndFlush(foreign);

        assertThat(contributorQueries.addressOwners(
                        Objects.requireNonNull(fixture.provider().getId()), new String[] {"owned-" + address, address}))
                .extracting(AddressOwner::getAddress, AddressOwner::getUserId)
                .containsExactlyInAnyOrder(
                        tuple("owned-" + address, author.getId()),
                        tuple("owned-" + address, committer.getId()),
                        tuple("owned-" + address, coAuthor.getId()),
                        tuple("owned-" + address, profile.getId()));
    }

    /** Only the committer of a commit by others wrote nothing in the change. */
    @Test
    void shouldTellTheAuthorsOfAChangeFromItsCommitters() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        long pull = Objects.requireNonNull(recordedPullRequest(fixture).sourceId());
        var author = person(fixture, "author");
        var committer = person(fixture, "committer");
        var coAuthor = person(fixture, "co-author");
        var rebased = commit(fixture, "a", author, committer);
        contributors.upsertContributor(rebased.getId(), committer.getId(), "COMMITTER", "B", "b@example.com", 1);
        contributors.upsertContributor(rebased.getId(), coAuthor.getId(), "CO_AUTHOR", "C", "c@example.com", 2);
        var both = person(fixture, "both");
        var own = commit(fixture, "b", both, both);
        for (var commit : List.of(rebased, own))
            jdbc.update(
                    "INSERT INTO commit_pull_request(commit_id,pull_request_id) VALUES (?,?)", commit.getId(), pull);

        assertThat(contributorQueries.diffContributors(pull))
                .containsExactlyInAnyOrder(author.getId(), committer.getId(), coAuthor.getId(), both.getId());
        assertThat(contributorQueries.diffAuthors(pull))
                .containsExactlyInAnyOrder(author.getId(), coAuthor.getId(), both.getId());
    }

    private User person(Fixture fixture, String login) {
        return users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                login + "-" + UUID.randomUUID(),
                fixture.provider()));
    }

    private Commit commit(Fixture fixture, String digit, @Nullable User author, @Nullable User committer) {
        var commit = new Commit();
        commit.setSha(digit.repeat(40));
        commit.setMessage("Work on the repository");
        commit.setAuthoredAt(Instant.now());
        commit.setCommittedAt(Instant.now());
        commit.setRepository(fixture.repository());
        if (author != null) commit.setAuthor(author);
        if (committer != null) commit.setCommitter(committer);
        return commits.saveAndFlush(commit);
    }

    private ItemRef recordedPullRequest(Fixture fixture) {
        return recordedPullRequest(fixture, 41);
    }

    private ItemRef recordedPullRequest(Fixture fixture, int number) {
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(Objects.requireNonNull(fixture.provider().getId()));
        pull.setRepository(fixture.repository());
        pull.setNumber(number);
        pull.setTitle("A change read for its sources");
        pull.setBody("Its record sources are read for freshness.");
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(fixture.author());
        pull.setHtmlUrl(fixture.repository().getHtmlUrl() + "/pull/" + number);
        pull.setCreatedAt(Instant.parse("2026-10-01T10:00:00Z"));
        pull.setUpdatedAt(Instant.parse("2026-10-01T10:00:00Z"));
        pull.setHeadRefOid("e".repeat(40));
        pull.setBaseRefOid("f".repeat(40));
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        pull = pulls.saveAndFlush(pull);
        ItemRef holder = importRepository(
                fixture.workspace().getId(), fixture.repository().getId());
        return writer.upsert(new ItemRegistration(
                holder.workspaceId(), ScmItemEvents.PULL_REQUEST, pull.getId(), holder.itemId(), null));
    }

    private Fixture fixture(IdentityProviderType type) {
        return fixture(type, "/source");
    }

    private Fixture fixture(IdentityProviderType type, String repositoryPath) {
        String slug = "scm-source-" + UUID.randomUUID();
        String url = type == IdentityProviderType.GITHUB ? "https://github.com" : "https://gitlab.example.test";
        var provider = providers
                .findByTypeAndServerUrl(type, url)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, url)));
        Workspace workspace = type == IdentityProviderType.GITHUB
                ? WorkspaceTestFixtures.persistInstallationWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.installationWorkspace(
                                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), slug),
                        ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE))
                : WorkspaceTestFixtures.persistGitLabWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug),
                        url);
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("source");
        repository.setNameWithOwner(slug + repositoryPath);
        repository.setHtmlUrl(url + "/" + slug + repositoryPath);
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setPushedAt(Instant.now());
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository = repositories.saveAndFlush(repository);
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId()));
        var author = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), slug + "-author", provider));
        return new Fixture(workspace, provider, repository, author);
    }

    private record Fixture(Workspace workspace, IdentityProvider provider, Repository repository, User author) {}

    private Workspace connectedWorkspace(IdentityProviderType type, String url, String slug) {
        return type == IdentityProviderType.GITHUB
                ? WorkspaceTestFixtures.persistInstallationWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.installationWorkspace(
                                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), slug),
                        ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE))
                : WorkspaceTestFixtures.persistGitLabWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug),
                        url);
    }

    private void assertPublishesDeclaredState(ItemSnapshot snapshot) {
        var dimensions = descriptors
                .descriptorFor(snapshot.item().kind())
                .orElseThrow()
                .reviewCapabilities()
                .reviewOnStateDimensions();
        assertThat(dimensions)
                .isNotEmpty()
                .allSatisfy(dimension -> assertThat(dimension.values())
                        .extracting(ReviewStateValue::value)
                        .contains(snapshot.state().get(dimension.key())));
    }

    private void assertUnavailable(ItemRef item, ItemCaptureCode code) {
        assertThatThrownBy(() -> sources.pin(item, null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(code));
    }
}
