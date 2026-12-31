package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.facts;
import static de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.change;
import static de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.message;
import static de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.place;
import static de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.work;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.longThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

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
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackNotSentException;
import de.tum.cit.aet.hephaestus.ai.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.mentoring.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.delivery.FeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedSourceFingerprints;
import de.tum.cit.aet.hephaestus.reviews.context.ItemEvidenceCapture;
import de.tum.cit.aet.hephaestus.reviews.handler.RetainedFeedbackTestData;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.PracticeStandingService;
import de.tum.cit.aet.hephaestus.reviews.result.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFreshness;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.result.ResultsNow;
import de.tum.cit.aet.hephaestus.reviews.result.UnattributedResults;
import de.tum.cit.aet.hephaestus.reviews.result.dto.PracticeStandingDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.PracticeStandingResultDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStanding;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Work;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.api.WorkRelationDTO.WorkRelationKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.integrations.github.subissue.GitHubSubIssueSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.commit.MergeRequestCommitRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring.GitLabStoppedProjectService;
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
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmContributorQueryRepository.AddressLink;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmContributorQueryRepository.AddressOwner;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries;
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
import de.tum.cit.aet.hephaestus.work.spi.ReviewStateValue;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.work.spi.ToolWorkPeople.Part;
import de.tum.cit.aet.hephaestus.work.spi.WorkPeople;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import java.nio.charset.StandardCharsets;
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
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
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
    private ItemRepository itemRows;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private ResultsNow resultsNow;

    @Autowired
    private ScmItemService sources;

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
    private UserRepository users;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ItemEventRepository events;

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

    @MockitoSpyBean
    private StoredWorkReader stored;

    @Autowired
    private MergeRequestCommitRepository mergeRequestCommits;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private CommitContributorRepository contributors;

    @Autowired
    private ScmContributorQueryRepository contributorQueries;

    @Autowired
    private WorkPeople workPeople;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepositoryMonitorService monitorService;

    @Autowired
    private GitLabStoppedProjectService stoppedProjects;

    @Autowired
    private FeedbackRepository feedbackRows;

    @Autowired
    private FeedbackCopyRepository copies;

    @Autowired
    private FeedbackTargetResolver targets;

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
        // Only a hand-written row lacks a parent. The check stops at the missing parent, before it reads the work, so
        // the source id names no pull request.
        var orphan = writer.importRoot(
                new ItemRegistration(
                        workspaceId,
                        ScmItemEvents.PULL_REQUEST,
                        fixture.repository().id(),
                        null),
                WorkspaceTestFixtures.sourceId(workspaceId));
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
    void shouldReadOnlyConfirmedReferencesWithTheSameStatementCountForOneOrManyItems(IdentityProviderType type) {
        var fixture = fixture(type);
        long workspace = fixture.workspace().getId();
        var repository = fixture.repository();
        var root = importRepository(workspace, repository.id());
        var issues = new ArrayList<ItemRef>();
        for (int i = 1; i <= 20; i++)
            issues.add(writer.upsert(new ItemRegistration(
                    workspace,
                    ScmItemEvents.ISSUE,
                    progressIssue(fixture, i, null).id(),
                    root.itemId())));
        assertThat(references.references(workspace, 73L, issues)).isEmpty();
        confirmPublic(workspace);
        var small = reads.measure(() -> references.references(workspace, 73L, List.of(issues.getFirst())));
        var large = reads.measure(() -> references.references(workspace, 73L, issues));
        assertThat(large.value()).hasSize(issues.size());
        var first = (ProviderReference.Visible)
                Objects.requireNonNull(large.value().get(issues.getFirst().itemId()));
        assertThat(first.title()).isEqualTo("Tracked work 1");
        assertThat(((ProviderReference.VisiblePlace) Objects.requireNonNull(first.place())).path())
                .isEqualTo(repository.path());
        assertThat(large.cost().statements()).isEqualTo(small.cost().statements());
        jdbc.update(
                "UPDATE " + repository.connectedTable() + " SET unavailable_since=now() WHERE workspace_id=?",
                workspace);
        assertThat(references.references(workspace, 73L, issues)).isEmpty();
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
        long issueId = issue.id();
        var target = writer.upsert(new ItemRegistration(workspace, ScmItemEvents.ISSUE, issueId, pull.parentId()));
        confirmPublic(workspace);
        var names = references.references(workspace, 73L, List.of(pull, target));
        var change = (ProviderReference.Visible) Objects.requireNonNull(names.get(pull.itemId()));
        var task = (ProviderReference.Visible) Objects.requireNonNull(names.get(target.itemId()));
        Map<Long, ProviderReference> requested = Map.of(pullId, change, issueId, task);
        assertThat(linked.resolve(workspace, 73L, requested))
                .containsEntry(pullId, new ScmLinkedWork.Resolved(pull.itemId(), false));
        closes(pullId, issueId);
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
        var root = importRepository(workspace, fixture.repository().id());
        var item = writer.upsert(new ItemRegistration(workspace, ScmItemEvents.ISSUE, issue.id(), root.itemId()));
        confirmPublic(workspace);
        assertThat(references.references(workspace, 73L, List.of(item))).containsKey(item.itemId());
        change(jdbc, issue, Map.of("confidential", true, "deleted_at", Timestamp.from(Instant.now())));
        assertThat(references.references(workspace, 73L, List.of(item))).isEmpty();
    }

    private ItemRef importRepository(long workspace, long repository) {
        return writer.importRoot(
                new ItemRegistration(workspace, ScmItemEvents.REPOSITORY, repository, null),
                WorkspaceTestFixtures.sourceId(workspace));
    }

    @Test
    void shouldKeepARepositoryThatTwoGitLabAccountsReadUntilBothLoseAccess() {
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
        StoredWorkFixtures.connect(jdbc, workspaceId, second, repository);
        var registration = new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, repository.id(), null);
        var item = writer.importRoot(registration, first);
        assertThat(writer.importRoot(registration, second)).isEqualTo(item);
        var asked = List.of(item);
        confirmPublic(workspaceId);

        var name = (ProviderReference.Visible) Objects.requireNonNull(
                references.references(workspaceId, 73L, asked).get(item.itemId()));
        assertThat(name.origin().sourceKey()).isEqualTo(String.valueOf(first));
        assertThat(monitored.repositories(workspaceId)).containsOnlyKeys(item.itemId());
        assertThat(sources.labels(workspaceId, asked)).containsOnlyKeys(item.itemId());

        String unavailable =
                "UPDATE gitlab.connected_project SET unavailable_since=now() WHERE workspace_id=? AND connection_id=?";
        jdbc.update(unavailable, workspaceId, first);
        assertThat(references.references(workspaceId, 73L, asked)).containsOnlyKeys(item.itemId());
        jdbc.update(
                "DELETE FROM gitlab.connected_project WHERE workspace_id=? AND connection_id=?", workspaceId, first);
        var left = (ProviderReference.Visible) Objects.requireNonNull(
                references.references(workspaceId, 73L, asked).get(item.itemId()));
        assertThat(left.origin().sourceKey())
                .as("the older connection stopped reading the project")
                .isEqualTo(String.valueOf(second));
        jdbc.update(unavailable, workspaceId, second);
        assertThat(references.references(workspaceId, 73L, asked)).isEmpty();
    }

    @Test
    void shouldNameTheWorkThroughTheCurrentConnectionWhenAReferenceNamesTheOneBefore() {
        var fixture = fixture(IdentityProviderType.GITLAB);
        var workspace = fixture.workspace();
        long id = workspace.getId();
        var registration = new ItemRegistration(
                id, ScmItemEvents.REPOSITORY, fixture.repository().id(), null);
        var previous = writer.importRoot(registration, WorkspaceTestFixtures.sourceId(id));
        confirmPublic(id);
        assertThat(references.references(id, 73L, List.of(previous))).containsOnlyKeys(previous.itemId());

        var ended = connections.findActive(id, IntegrationKind.GITLAB).orElseThrow();
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(ended);
        WorkspaceTestFixtures.connectGitLab(
                connections, workspace, fixture.provider().getServerUrl());
        long replacement = WorkspaceTestFixtures.sourceId(id);
        jdbc.update("""
            UPDATE gitlab.connected_project SET connection_id=?, proof_connection_id=NULL,
                proof_access_generation=NULL, public_observation_at=NULL, repository_visibility_confirmed_at=NULL
            WHERE workspace_id=?
            """, replacement, id);
        confirmPublic(id);
        var current = writer.importRoot(registration, replacement);
        assertThat(current.itemId()).isEqualTo(previous.itemId());
        assertThat(references.references(id, 73L, List.of(current))).containsOnlyKeys(current.itemId());
        var name = (ProviderReference.Visible) Objects.requireNonNull(
                references.references(id, 73L, List.of(previous)).get(previous.itemId()));
        assertThat(name.origin().sourceKey()).isEqualTo(String.valueOf(replacement));
        assertThat(sourceAccess.permits(previous, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
    }

    private void confirmPublic(long workspace) {
        for (String connected : List.of("github.connected_repository", "gitlab.connected_project"))
            jdbc.update(
                    "UPDATE " + connected
                            + " SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                            + WorkspaceTestFixtures.withCurrentAccess(connected) + " WHERE workspace_id=?",
                    workspace);
    }

    private void connect(long workspace, Place repository) {
        StoredWorkFixtures.connect(jdbc, workspace, WorkspaceTestFixtures.sourceId(workspace), repository);
    }

    /** The workspace now takes the tool's repository with this id at the same path. */
    private void connectAs(Fixture fixture, long nativeId) {
        jdbc.update(
                "UPDATE " + fixture.repository().connectedTable() + " SET native_id=? WHERE id=?",
                nativeId,
                fixture.monitorId());
    }

    private void disconnect(Fixture fixture) {
        jdbc.update("DELETE FROM " + fixture.repository().connectedTable() + " WHERE id=?", fixture.monitorId());
    }

    private boolean monitors(long workspace, Place repository) {
        return stored.monitors(workspace, WorkspaceTestFixtures.sourceId(workspace), repository.id(), false);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldResolveOnlyTheExactMonitoredNativeRepositoryAndAuthorizeWithoutGit(IdentityProviderType type) {
        var fixture = fixture(type);
        long workspaceId = fixture.workspace().getId();
        var root = importRepository(workspaceId, fixture.repository().id());
        var reference =
                Objects.requireNonNull(monitored.repositories(workspaceId).get(root.itemId()));
        assertThat(reference.repositoryItemId()).isEqualTo(root.itemId());
        assertThat(reference.monitorId()).isEqualTo(fixture.monitorId());
        assertThat(reference.nameWithOwner()).isEqualTo(fixture.repository().path());
        assertThat(sourceAccess.permits(root, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isTrue();
        var foreign = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace(
                "foreign-access-" + UUID.randomUUID().toString().substring(0, 12)));
        assertThat(monitored.repositories(foreign.getId())).isEmpty();
        assertThat(sourceAccess.permits(
                        new ItemRef(foreign.getId(), root.itemId(), root.kind(), root.sourceId(), null),
                        SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        var otherProvider = providers.saveAndFlush(
                new IdentityProvider(type, "https://other-" + UUID.randomUUID() + ".example.test"));
        var other = place(
                jdbc,
                otherProvider,
                fixture.repository().path(),
                fixture.repository().nativeId(),
                "PUBLIC");
        var otherItem = writer.importRoot(
                new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, other.id(), null),
                WorkspaceTestFixtures.sourceId(workspaceId));
        assertThat(monitored.repositories(workspaceId)).containsOnlyKeys(root.itemId());
        assertThat(sourceAccess.permits(otherItem, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        connectAs(fixture, fixture.repository().nativeId() == 13L ? 14L : 13L);
        assertThat(monitored.repositories(workspaceId)).isEmpty();
        assertThat(sourceAccess.permits(root, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        connectAs(fixture, fixture.repository().nativeId());
        writer.remove(workspaceId, root.itemId(), Instant.now());
        assertThat(monitored.repositories(workspaceId)).isEmpty();
        assertThat(sourceAccess.permits(root, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        writer.reconnect(root, WorkspaceTestFixtures.sourceId(workspaceId));
        assertThat(monitored.repositories(workspaceId)).containsOnlyKeys(root.itemId());
        assertThat(sourceAccess.permits(root, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isTrue();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepKindsParentsAndProviderIdentitiesDistinct(IdentityProviderType type) throws Exception {
        var fixture = fixture(type);
        // GitHub gives an issue and a pull request of one repository different numbers.
        int number = type == IdentityProviderType.GITHUB ? 8 : 7;
        var issue = stored(fixture, false, 7, "An issue", "Issue body", Instant.now());
        long author = fixture.author().getId();
        message(jdbc, issue, author, "second", Instant.parse("2026-10-02T10:00:00Z"));
        message(jdbc, issue, author, "first", Instant.parse("2026-10-01T10:00:00Z"));
        var secondAssignee = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "assignee-" + UUID.randomUUID(),
                fixture.provider()));
        var pull = stored(fixture, true, number, "A pull request", "Description", Instant.now());
        onCommits(pull, "b".repeat(40), "a".repeat(40));
        assign(pull.id(), fixture.author());
        assign(pull.id(), secondAssignee);
        closes(pull.id(), issue.id());
        ItemRef holder = importRepository(
                fixture.workspace().getId(), fixture.repository().id());
        ItemRef issueRef = writer.upsert(
                new ItemRegistration(holder.workspaceId(), ScmItemEvents.ISSUE, issue.id(), holder.itemId()));
        ItemRef pullRef = writer.upsert(
                new ItemRegistration(holder.workspaceId(), ScmItemEvents.PULL_REQUEST, pull.id(), holder.itemId()));
        var issueSnapshot = sources.pin(issueRef, null);
        var pullSnapshot = sources.pin(pullRef, null);
        // The stored-work version is the pinned one, with the issue's discussion and the closing-issue context.
        assertThat(sources.currentVersion(issueRef)).contains(issueSnapshot.version());
        assertThat(sources.currentVersion(pullRef)).contains(pullSnapshot.version());
        assertThat(issueSnapshot.label().noun()).isEqualTo("issue");
        assertThat(issueSnapshot.label().label()).isEqualTo("#7");
        assertThat(pullSnapshot.label().label()).isEqualTo(type == IdentityProviderType.GITLAB ? "!7" : "#8");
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
                    .isEqualTo(fixture.repository().id());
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
                new ItemRegistration(holder.workspaceId(), ScmItemEvents.ISSUE, pull.id(), holder.itemId()));
        assertThatThrownBy(() -> sources.pin(wrongKind, null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class, e -> assertThat(e.code()).isEqualTo(ItemCaptureCode.ITEM_REMOVED));
        long review = review(pull, person(fixture, "reviewer"), "Review words", "a".repeat(40), Instant.now());
        var reviewRef = writer.upsert(new ItemRegistration(
                holder.workspaceId(), ScmItemEvents.PULL_REQUEST_REVIEW, review, pullRef.itemId()));
        var reviewSnapshot = sources.pin(reviewRef, null);
        assertThat(reviewSnapshot.roles()).extracting(RoleHolder::role).containsExactly(AboutRole.REVIEWER);
        var second = connectedWorkspace(type, fixture.provider().getServerUrl(), "second-" + UUID.randomUUID());
        connect(second.getId(), fixture.repository());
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
        var submitted = new ScmDomainEvent.ReviewSubmitted(payloads().review(review), context);
        transactions.executeWithoutResult(status -> publisher.publishEvent(submitted));
        transactions.executeWithoutResult(status -> publisher.publishEvent(submitted));
        for (long workspaceId : List.of(holder.workspaceId(), second.getId())) {
            var repositoryItem =
                    importRepository(workspaceId, fixture.repository().id());
            var parent = writer.upsert(
                    new ItemRegistration(workspaceId, ScmItemEvents.PULL_REQUEST, pull.id(), repositoryItem.itemId()));
            var child = writer.upsert(
                    new ItemRegistration(workspaceId, ScmItemEvents.PULL_REQUEST_REVIEW, review, parent.itemId()));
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
        connect(otherFixture.workspace().getId(), fixture.repository());
        var otherRoot = importRepository(
                otherFixture.workspace().getId(), otherFixture.repository().id());
        var wrongIssueParent = writer.upsert(
                new ItemRegistration(otherRoot.workspaceId(), ScmItemEvents.ISSUE, issue.id(), otherRoot.itemId()));
        var wrongPullParent = writer.upsert(new ItemRegistration(
                otherRoot.workspaceId(), ScmItemEvents.PULL_REQUEST, pull.id(), otherRoot.itemId()));
        var wrongReviewAncestor = writer.upsert(new ItemRegistration(
                otherRoot.workspaceId(), ScmItemEvents.PULL_REQUEST_REVIEW, review, wrongPullParent.itemId()));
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
            historicalCommit.setRepositoryId(fixture.repository().id());
            historicalCommit.setAuthor(past);
            historicalCommits.add(commits.saveAndFlush(historicalCommit));
        }
        var treeRequest = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(RepositoryTreeContentSource.KIND), "3.4.0", 3);
        assertThatCode(() -> sources.capture(pullSnapshot, treeRequest)).doesNotThrowAnyException();
        // The control: the same person's commit on the pull request makes them a subject, and the capture refuses.
        Long refusingCommit = historicalCommits.getFirst().getId();
        contains(pull.id(), refusingCommit);
        try {
            assertThatThrownBy(() -> sources.capture(pullSnapshot, treeRequest))
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
        } finally {
            jdbc.update("DELETE FROM " + pull.table() + "_commit WHERE commit_id=?", refusingCommit);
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
        change(jdbc, pull, Map.of("merged_at", Timestamp.from(mergedAt)));
        assertThat(mergeTimes.mergedAt(holder.workspaceId(), List.of(issueRef, pullRef, reviewRef)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(pullRef.itemId(), mergedAt, reviewRef.itemId(), mergedAt));
        assertThatThrownBy(() -> mergeTimes.mergedAt(holder.workspaceId() + 1, List.of(pullRef)))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
        jdbc.update("UPDATE " + pull.table() + " SET merged_at=NULL WHERE id=?", pull.id());
        assertThat(mergeTimes.mergedAt(holder.workspaceId(), List.of(pullRef, reviewRef)))
                .isEmpty();
        change(jdbc, pull, Map.of("merged_at", Timestamp.from(mergedAt)));
        connectAs(fixture, fixture.repository().nativeId() == 13L ? 14L : 13L);
        assertThatThrownBy(() -> mergeTimes.mergedAt(holder.workspaceId(), List.of(pullRef)))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
        connectAs(fixture, fixture.repository().nativeId());
        writer.remove(holder.workspaceId(), pullRef.itemId(), Instant.now());
        assertThat(mergeTimes.mergedAt(holder.workspaceId(), List.of(pullRef, reviewRef)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(pullRef.itemId(), mergedAt, reviewRef.itemId(), mergedAt));
        writer.restore(holder.workspaceId(), pullRef.itemId());
        var missingTiming = writer.upsert(new ItemRegistration(
                holder.workspaceId(), ScmItemEvents.PULL_REQUEST, Long.MAX_VALUE - 1, holder.itemId()));
        assertThat(mergeTimes.mergedAt(holder.workspaceId(), List.of(missingTiming, pullRef)))
                .as("work without merge facts keeps an unknown merge time, and the other work keeps its own")
                .containsExactlyEntriesOf(Map.of(pullRef.itemId(), mergedAt));

        change(jdbc, pull, Map.of("base_sha", "c".repeat(40)));
        assertThat(sources.pin(pullRef, null).version()).isNotEqualTo(pullSnapshot.version());
        assertThatThrownBy(() -> sources.pin(pullRef, pullSnapshot.version()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        e -> assertThat(e.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
        var foreign = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("foreign-" + UUID.randomUUID()));
        var spoof = new ItemRef(
                foreign.getId(), issueRef.itemId(), issueRef.kind(), issueRef.sourceId(), issueRef.parentId());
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
        describe(issue, "A changed issue body");
        var relinked = sources.pin(pullRef, null).version();
        assertThat(relinked).isNotEqualTo(rebased);
        assertThat(sources.currentVersion(pullRef)).contains(relinked);
        assertThat(sources.currentVersion(issueRef))
                .contains(sources.pin(issueRef, null).version());
        describe(pull, "A changed description");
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
        var issue = stored(fixture, false, 8, "A titled issue", "Issue body", Instant.now());
        long issueId = issue.id();
        var pull = stored(fixture, true, 9, "A titled pull request", "Description", Instant.now());
        onCommits(pull, "b".repeat(40), "a".repeat(40));
        long pullId = pull.id();
        ItemRef holder = importRepository(
                fixture.workspace().getId(), fixture.repository().id());
        var titledWork = Map.of(
                writer.upsert(
                        new ItemRegistration(holder.workspaceId(), ScmItemEvents.ISSUE, issueId, holder.itemId())),
                "A titled issue",
                writer.upsert(new ItemRegistration(
                        holder.workspaceId(), ScmItemEvents.PULL_REQUEST, pullId, holder.itemId())),
                "A titled pull request");
        for (var work : titledWork.entrySet()) {
            ItemRef ref = work.getKey();
            long source = Objects.requireNonNull(ref.sourceId());
            String table = StoredWorkFixtures.workTable(jdbc, source);
            var titled = new ProductItemQuery.CurrentWorkVersion.Known(
                    sources.pin(ref, null).version().value());
            assertThat(productItems.currentWorkVersion(ref.workspaceId(), ref.itemId()))
                    .isEqualTo(titled);
            for (String missing : List.of("NULL", "'   '")) {
                jdbc.update("UPDATE " + table + " SET title=" + missing + " WHERE id=?", source);
                assertThatThrownBy(() -> sources.currentVersion(ref))
                        .isInstanceOfSatisfying(
                                ItemCaptureException.class,
                                failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
                assertThat(productItems.currentWorkVersion(ref.workspaceId(), ref.itemId()))
                        .isEqualTo(ProductItemQuery.CurrentWorkVersion.Unknown.INSTANCE);
            }
            jdbc.update("UPDATE " + table + " SET title=? WHERE id=?", work.getValue(), source);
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
        var pull = stored(fixture, true, 7, "A pull request", "Description", Instant.now());
        onCommits(pull, "b".repeat(40), null);
        var context = EventContext.forSync(fixture.workspace().getId(), null, type, Instant.now());
        long pullId = pull.id();
        var headless = new ScmDomainEvent.PullRequestCreated(payloads().change(pull.id()), context);
        transactions.executeWithoutResult(status -> publisher.publishEvent(headless));
        transactions.executeWithoutResult(status -> publisher.publishEvent(headless));
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().id());
        var item = writer.upsert(new ItemRegistration(
                fixture.workspace().getId(), ScmItemEvents.PULL_REQUEST, pull.id(), holder.itemId()));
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
        onCommits(pull, "b".repeat(40), "a".repeat(40));
        var captured = sources.pin(item, null).version();
        var event = Objects.requireNonNull(transactions.execute(status -> {
            var published = new ScmDomainEvent.PullRequestCreated(payloads().change(pullId), context);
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
            progress(parent, 2, 0);
        }
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().id());
        var item = writer.upsert(
                new ItemRegistration(fixture.workspace().getId(), ScmItemEvents.ISSUE, parent.id(), holder.itemId()));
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

        changeChildState(child, true, context, type);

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

        changeChildState(child, false, context, type);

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
                fixture.workspace().getId(), fixture.repository().id());
        var item = writer.upsert(
                new ItemRegistration(fixture.workspace().getId(), ScmItemEvents.ISSUE, parent.id(), holder.itemId()));
        var unknown = sources.pin(item, null).version();
        change(jdbc, parent, Map.of("last_sync_at", Timestamp.from(Instant.now())));
        assertThat(sources.pin(item, null).version()).isEqualTo(unknown);
        progress(parent, 2, 0);
        var before = sources.pin(item, null).version();
        assertThat(before).isNotEqualTo(unknown);
        progress(parent, 2, 1);
        assertThat(sources.pin(item, null).version()).isNotEqualTo(before);
        assertThatThrownBy(() -> sources.pin(item, before)).isInstanceOf(ItemCaptureException.class);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNoLongerHoldAParentResultWhenTheNativeChildFlowChangesItsProgress(IdentityProviderType type) {
        var fixture = fixture(type);
        var parent = progressIssue(fixture, 40, null);
        var child = progressIssue(fixture, 41, parent);
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().id());
        var item = writer.upsert(
                new ItemRegistration(fixture.workspace().getId(), ScmItemEvents.ISSUE, parent.id(), holder.itemId()));
        var scenario = parentScenario(fixture, item);
        var prior =
                resultData.result(scenario, ResultOutcome.NOT_MET, Instant.now().minusSeconds(30));
        var closedContext = progressContext(fixture, type);
        changeChildState(child, true, closedContext, type);
        assertThat(lapsed(prior)).isEqualTo(NoLongerHolds.WORK_CHANGED);
        var closedResult =
                resultData.result(scenario, ResultOutcome.MET, Instant.now().minusSeconds(1));
        changeChildState(child, false, progressContext(fixture, type), type);
        assertThat(lapsed(closedResult)).isEqualTo(NoLongerHolds.WORK_CHANGED);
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
            progress(parent, 3, 0);
        }
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().id());
        var item = writer.upsert(
                new ItemRegistration(fixture.workspace().getId(), ScmItemEvents.ISSUE, parent.id(), holder.itemId()));
        changeChildState(child, true, progressContext(fixture, type), type);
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
            assertThat(jdbc.queryForObject(
                            "SELECT sub_issues_total = 3 AND sub_issues_completed IS NULL FROM github.issue WHERE id=?",
                            Boolean.class,
                            parent.id()))
                    .isTrue();
        }
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNoLongerHoldAReopenedParentResultWhenTheSameChildClosesAgain(IdentityProviderType type) {
        var fixture = fixture(type);
        var parent = progressIssue(fixture, 60, null);
        var child = progressIssue(fixture, 61, parent);
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().id());
        var item = writer.upsert(
                new ItemRegistration(fixture.workspace().getId(), ScmItemEvents.ISSUE, parent.id(), holder.itemId()));
        var scenario = parentScenario(fixture, item);
        changeChildState(child, true, progressContext(fixture, type), type);
        var closedVersion = sources.pin(item, null).version();
        changeChildState(child, false, progressContext(fixture, type), type);
        var reopenedVersion = sources.pin(item, null).version();
        assertThat(reopenedVersion).isNotEqualTo(closedVersion);
        var at = Instant.now();
        var reopened = resultData.result(scenario, ResultOutcome.MET, at, at, reopenedVersion.value());
        assertThat(results.forDevelopersSince(
                        item.workspaceId(), List.of(scenario.account().getId()), Instant.EPOCH, true))
                .extracting(row -> row.id())
                .containsExactly(reopened.getId());

        changeChildState(child, true, progressContext(fixture, type), type);

        assertThat(sources.pin(item, null).version()).isEqualTo(closedVersion);
        assertThat(results.forDevelopersSince(
                        item.workspaceId(), List.of(scenario.account().getId()), Instant.EPOCH, true))
                .isEmpty();
        assertThat(lapsed(reopened)).isEqualTo(NoLongerHolds.WORK_CHANGED);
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
        var holder = importRepository(workspaceId, fixture.repository().id());
        var item = writer.upsert(new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issue.id(), holder.itemId()));
        var scenario = parentScenario(fixture, item);
        long developer = Objects.requireNonNull(scenario.account().getId());
        var start = Instant.now().minus(1, ChronoUnit.HOURS);
        List<Result> recorded = new ArrayList<>();
        Runnable more = () -> {
            for (int index = 0; index < 3; index++) {
                var at = start.plusSeconds(60L * recorded.size());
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
        var holder = importRepository(workspaceId, fixture.repository().id());
        List<ItemRef> refs = new ArrayList<>();
        Runnable more = () -> {
            for (int index = 0; index < 3; index++) {
                var issue = progressIssue(fixture, 300 + refs.size(), null);
                if (refs.size() % 3 == 2) {
                    change(jdbc, issue, Map.of("deleted_at", Timestamp.from(Instant.now())));
                }
                refs.add(writer.upsert(
                        new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issue.id(), holder.itemId())));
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

        // Each additional item reads its work row and checks the current monitor and connection. Nothing tells the
        // tool of an id, so work of GitLab is asked for at GitHub first: one statement for each kind, and its monitor.
        assertThat(cost.get()).isEqualTo(few + (type == IdentityProviderType.GITHUB ? 18 : 36));

        var later = refs.get(1);
        var transferred = reads.measure(() -> {
            var checks = sourceAccess.prepareChecks(refs, purpose, audience);
            assertThat(Objects.requireNonNull(checks.get(refs.getFirst())).getAsBoolean())
                    .isTrue();
            CompletableFuture.runAsync(() -> jdbc.update(
                            "UPDATE " + StoredWorkFixtures.workTable(type == IdentityProviderType.GITHUB, false)
                                    + " SET deleted_at = now() WHERE id = ?",
                            later.sourceId()))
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
        var holder = importRepository(workspaceId, fixture.repository().id());
        var issue = progressIssue(fixture, 330, null);
        var ref = writer.upsert(new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issue.id(), holder.itemId()));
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
                new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, repository.id(), null),
                WorkspaceTestFixtures.sourceId(workspaceId));
        var firstWork = progressIssue(fixture, 310, null);
        var nextWork = progressIssue(fixture, 311, null);
        var firstItem =
                writer.upsert(new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, firstWork.id(), holder.itemId()));
        var nextItem =
                writer.upsert(new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, nextWork.id(), holder.itemId()));
        var at = Instant.now();
        var first = resultData.result(parentScenario(fixture, firstItem), ResultOutcome.MET, at);
        var next = resultData.result(parentScenario(fixture, nextItem), ResultOutcome.MET, at);
        retainCompleteCustody(first);
        retainCompleteCustody(next);

        var other = connectedWorkspace(type, fixture.provider().getServerUrl(), "still-monitors-" + UUID.randomUUID());
        connect(other.getId(), repository);
        doAnswer(call -> {
                    var work = call.callRealMethod();
                    // Authorization already accepted the first result's repository. Revoke access before the next
                    // check.
                    CompletableFuture.runAsync(() -> disconnect(fixture)).join();
                    return work;
                })
                .when(itemAccess)
                .work(ScmItemEvents.ISSUE, firstWork.id());

        var checked = authorization.checkAll(
                workspaceId, facts(List.of(first, next)), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);

        assertThat(checked)
                .containsOnlyKeys(first.getId(), next.getId())
                .hasEntrySatisfying(
                        first.getId(), check -> assertThat(check.permitted()).isTrue())
                .hasEntrySatisfying(
                        next.getId(), check -> assertThat(check.permitted()).isFalse());
        assertThat(monitors(workspaceId, repository)).isFalse();
        assertThat(monitors(other.getId(), repository)).isTrue();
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
                new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, repository.id(), null),
                WorkspaceTestFixtures.sourceId(workspaceId));
        var firstWork = progressIssue(fixture, 320, null);
        var nextWork = progressIssue(fixture, 321, null);
        var firstItem =
                writer.upsert(new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, firstWork.id(), holder.itemId()));
        var nextItem =
                writer.upsert(new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, nextWork.id(), holder.itemId()));
        var scenario = parentScenario(fixture, firstItem);
        var onNext = new ReviewIntegrationData.Scenario(
                scenario.workspace(),
                scenario.account(),
                scenario.practice(),
                itemRows.findByIdAndWorkspaceId(nextItem.itemId(), workspaceId).orElseThrow());
        var at = Instant.now().minus(1, ChronoUnit.HOURS);
        retainCompleteCustody(resultData.result(scenario, ResultOutcome.MET, at));
        retainCompleteCustody(resultData.result(onNext, ResultOutcome.MET, at.plusSeconds(1)));
        long first = firstWork.id();
        long next = nextWork.id();
        var withdrawn = new AtomicBoolean();
        doAnswer(call -> {
                    var work = call.callRealMethod();
                    // Whichever work the read checks first, the other is checked after the withdrawal commits.
                    if (withdrawn.compareAndSet(false, true))
                        CompletableFuture.runAsync(() -> disconnect(fixture)).join();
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
            var during = strengths(standings.getStandings(workspaceId, QuoteAccess.CLOSED), slug);
            assertThat(withdrawn).isTrue();
            var after = strengths(standings.getStandings(workspaceId, QuoteAccess.CLOSED), slug);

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
        var holder = importRepository(workspaceId, fixture.repository().id());
        var issue = progressIssue(fixture, 331, null);
        var ref = writer.upsert(new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issue.id(), holder.itemId()));
        var purpose = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;
        var readCommitted = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        readCommitted.setReadOnly(true);

        var verdicts = readCommitted.execute(status -> {
            boolean before = sourceAccess.permits(ref, purpose);
            CompletableFuture.runAsync(
                            () -> jdbc.update("UPDATE github.issue SET deleted_at = now() WHERE id = ?", issue.id()))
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
        var holder = importRepository(workspaceId, fixture.repository().id());
        var item = writer.upsert(new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issue.id(), holder.itemId()));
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
        change(jdbc, issue, Map.of("deleted_at", Timestamp.from(Instant.now())));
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
        jdbc.update(
                type == IdentityProviderType.GITHUB
                        ? "UPDATE github.pull_request SET merged_by_id=? WHERE id=?"
                        : "UPDATE gitlab.merge_request SET merge_user_id=? WHERE id=?",
                refusing.getId(),
                pullId);
        assign(pullId, refusing);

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
        comment(pullRef, fixture.author(), "The author explains the change", "2026-10-01T11:00:00Z");
        comment(pullRef, refusing, "Words that no model may read", "2026-10-01T12:00:00Z");
        // A whole read of the discussion, so only the refusal leaves a part of it out.
        jdbc.update(
                type == IdentityProviderType.GITHUB
                        ? "UPDATE github.pull_request SET discussion_read_whole=TRUE WHERE id=?"
                        : "UPDATE gitlab.merge_request SET discussions_read_whole=TRUE,discussions_unstored_notes='NONE'"
                                + " WHERE id=?",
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

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldCaptureNoCommentThatHephaestusPostedOrThatIsDeleted(IdentityProviderType type) {
        var fixture = fixture(type);
        var pullRef = recordedPullRequest(fixture);
        comment(pullRef, fixture.author(), "The author explains the change", "2026-10-01T11:00:00Z");
        long posted = comment(pullRef, fixture.author(), "Edited words without a marker", "2026-10-01T12:00:00Z");
        long deleted = comment(pullRef, fixture.author(), "Words that were taken back", "2026-10-01T13:00:00Z");
        var feedback = RetainedFeedbackTestData.onWork(
                jdbc,
                feedbackRows,
                pullRef,
                Objects.requireNonNull(
                        resultData.member(fixture.workspace().getId()).getId()),
                FeedbackState.DELIVERED);
        boolean gitHub = type == IdentityProviderType.GITHUB;
        copies.saveAndFlush(RetainedFeedbackTestData.posted(
                feedback,
                FeedbackCopyKind.SUMMARY,
                0,
                gitHub ? "IC_posted" : "gid://gitlab/Note/" + posted,
                gitHub ? workOf(pullRef).url() + "#issuecomment-" + posted : null));

        assertThat(generalComments(pullRef))
                .contains("The author explains the change", "Words that were taken back")
                .doesNotContain("Edited words without a marker");

        jdbc.update("DELETE FROM " + (gitHub ? "github.comment" : "gitlab.note") + " WHERE native_id=?", deleted);
        assertThat(generalComments(pullRef))
                .contains("The author explains the change")
                .doesNotContain("Edited words without a marker", "Words that were taken back");
        var entry = new DiscussionEntries.Entry(DiscussionEntries.Kind.ISSUE_COMMENT, deleted);
        assertThat(stored.present(pullRef.workspaceId(), Objects.requireNonNull(pullRef.sourceId()), Set.of(entry)))
                .isEmpty();
    }

    private String generalComments(ItemRef pullRef) {
        var captured = sources.capture(
                sources.pin(pullRef, null),
                new CaptureRequest(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        1,
                        Set.of(PullRequestContentSource.CORE, GeneralReviewCommentContentSource.KIND),
                        "3.4.0",
                        3));
        return new String(
                Objects.requireNonNull(captured.files().get("context/general_comments.json")), StandardCharsets.UTF_8);
    }

    /** A review that an earlier release stored can have the id of a pull request, in its own tool or in the other. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldReadAPullRequestWhoseIdIsAlsoTheIdOfAReview(IdentityProviderType type) {
        var fixture = fixture(type);
        var pullRef = recordedPullRequest(fixture);
        var pinned = sources.pin(pullRef, null).version();
        long id = Objects.requireNonNull(pullRef.sourceId());
        for (var other : List.of(IdentityProviderType.GITHUB, IdentityProviderType.GITLAB)) {
            var reviewed = other == type ? fixture : fixture(other);
            long change =
                    Objects.requireNonNull(recordedPullRequest(reviewed, 42).sourceId());
            long reviewer = Objects.requireNonNull(reviewed.author().getId());
            if (other == IdentityProviderType.GITHUB)
                jdbc.update(
                        "INSERT INTO github.review(id,provider_id,native_id,pull_request_id,author_id,state,"
                                + "is_dismissed) VALUES (?,?,?,?,?,'APPROVED',false)",
                        id,
                        reviewed.repository().providerId(),
                        id,
                        change,
                        reviewer);
            else
                jdbc.update(
                        "INSERT INTO gitlab.approval(id,merge_request_id,user_id) VALUES (?,?,?)",
                        id,
                        change,
                        reviewer);

            assertThat(sources.pin(pullRef, null).version()).isEqualTo(pinned);
            assertThat(sourceAccess.permits(pullRef, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                    .isTrue();
            assertThat(mergeTimes.mergedAt(pullRef.workspaceId(), List.of(pullRef)))
                    .isEmpty();
            // The tools take the ids of their reviews from one sequence, so only one of them has a review with this id.
            jdbc.update(
                    "DELETE FROM " + (other == IdentityProviderType.GITHUB ? "github.review" : "gitlab.approval")
                            + " WHERE id = ?",
                    id);
        }
    }

    /** The row of a pull request is shared by workspaces, so its real id must open nothing in another workspace. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRefuseAnotherWorkspaceThatNamesTheRealRowBeforeItReadsTheRow(IdentityProviderType type) {
        var fixture = fixture(type);
        var pullRef = recordedPullRequest(fixture);
        long row = pullRef.sourceId();
        var stranger = fixture(type);
        long other = stranger.workspace().getId();
        var own = recordedPullRequest(stranger);
        var attempts = List.of(
                new ItemRef(
                        other,
                        pullRef.itemId(),
                        pullRef.kind(),
                        row,
                        pullRef.parentId(),
                        own.connectionId(),
                        own.sourceTool()),
                new ItemRef(
                        other, own.itemId(), own.kind(), row, own.parentId(), own.connectionId(), own.sourceTool()));
        assertThat(sources.pin(pullRef, null).item()).isEqualTo(pullRef);
        assertThat(sources.pin(own, null).item()).isEqualTo(own);
        clearInvocations(stored);

        attempts.forEach(this::assertRefused);
        assertThat(itemAccess.labels(other, List.of(pullRef.itemId()))).isEmpty();
        assertRowNotRead(row);

        var connection = connections
                .findActive(fixture.workspace().getId(), Objects.requireNonNull(IntegrationKind.of(type)))
                .orElseThrow();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(connection);
        clearInvocations(stored);

        attempts.forEach(this::assertRefused);
        assertRowNotRead(row);
        assertThat(sources.pin(own, null).item()).isEqualTo(own);
        assertThat(stored.change(row)).isPresent();
    }

    /** What Hephaestus stored stays, and nothing gives it out until the connection is back. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNotReadTheRowOfItsOwnItemWhileTheConnectionIsRevoked(IdentityProviderType type) {
        var fixture = fixture(type);
        long workspaceId = fixture.workspace().getId();
        var pullRef = recordedPullRequest(fixture);
        var issueRef = writer.upsert(new ItemRegistration(
                workspaceId,
                ScmItemEvents.ISSUE,
                progressIssue(fixture, 75, null).id(),
                Objects.requireNonNull(pullRef.parentId())));
        var refs = List.of(pullRef, issueRef);
        var mergedAt = Instant.parse("2026-10-14T10:00:00Z");
        change(jdbc, workOf(pullRef), Map.of("merged_at", Timestamp.from(mergedAt)));
        var pinned = refs.stream().map(ref -> sources.pin(ref, null)).toList();
        confirmPublic(workspaceId);
        assertThat(references.preview(workspaceId, 73L, refs)).containsOnlyKeys(pullRef.itemId(), issueRef.itemId());
        assertThat(sources.labels(workspaceId, refs)).containsOnlyKeys(pullRef.itemId(), issueRef.itemId());
        assertThat(mergeTimes.mergedAt(workspaceId, refs)).isEqualTo(Map.of(pullRef.itemId(), mergedAt));
        assertThat(refs)
                .allSatisfy(ref -> assertThat(sources.currentVersion(ref)).isPresent());
        var connection = connections
                .findActive(workspaceId, Objects.requireNonNull(IntegrationKind.of(type)))
                .orElseThrow();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connection = connections.saveAndFlush(connection);
        clearInvocations(stored);

        assertThat(sources.labels(workspaceId, refs)).isEmpty();
        assertThat(sources.modelLabels(workspaceId, refs)).isEmpty();
        assertThat(mergeTimes.mergedAt(workspaceId, refs)).isEmpty();
        for (var snapshot : pinned) {
            var ref = snapshot.item();
            assertThat(sourceAccess.permits(ref, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                    .isFalse();
            assertUnavailable(ref, ItemCaptureCode.ITEM_NOT_VISIBLE);
            assertNotVisible(() -> sources.currentVersion(ref));
            var source =
                    ref.kind().equals(ScmItemEvents.ISSUE) ? IssueContentSource.CORE : PullRequestContentSource.CORE;
            assertNotVisible(() -> sources.capture(
                    snapshot, new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(source), "3.4.0", 3)));
            assertRowNotRead(ref.sourceId());
        }
        assertThat(references.preview(workspaceId, 73L, refs)).isEmpty();

        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        assertThat(sources.labels(workspaceId, refs)).containsOnlyKeys(pullRef.itemId(), issueRef.itemId());
        assertThat(sources.pin(pullRef, null).item()).isEqualTo(pullRef);
    }

    private static void assertNotVisible(ThrowingCallable read) {
        assertThatThrownBy(read)
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
    }

    private void assertRefused(ItemRef item) {
        assertThat(sourceAccess.permits(item, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isFalse();
        assertUnavailable(item, ItemCaptureCode.ITEM_NOT_VISIBLE);
        assertThatThrownBy(() -> mergeTimes.mergedAt(item.workspaceId(), List.of(item)))
                .isInstanceOf(ItemCaptureException.class);
    }

    private void assertRowNotRead(long row) {
        verify(stored, never()).change(row);
        verify(stored, never()).revision(row);
        verify(stored, never()).issue(row);
        verify(stored, never()).sources(argThat(ids -> ids != null && ids.contains(row)));
    }

    private long comment(ItemRef pullRef, User author, String body, String createdAt) {
        return message(jdbc, workOf(pullRef), author.getId(), body, Instant.parse(createdAt));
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
                        + " github.pull_request_commit WHERE pull_request_id=?)",
                pullRef.sourceId());
        assertThat(sourceAccess.partlyErased(List.of(pullRef))).isEmpty();
        assertThat(deliverable(earlier)).isTrue();

        jdbc.update(
                "UPDATE git_commit SET authored_text_erased=true WHERE id IN (SELECT commit_id FROM"
                        + " github.pull_request_commit WHERE pull_request_id=?)",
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
        contains(pullRef.sourceId(), shared.getId());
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
            jdbc.update("UPDATE result SET source_kinds=NULL WHERE id=?", unnamedSource.getId());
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
                        fixture.repository().id()))
                .containsExactly(true, false);
    }

    /** An earlier result about a change whose one commit links nobody as its author. */
    private Result committedBy(Fixture fixture, ItemRef pullRef, String digit, User committer, String authorEmail) {
        var commit = commit(fixture, digit, null, committer);
        jdbc.update(
                "UPDATE git_commit SET author_email=?,committer_email='person@example.com' WHERE id=?",
                authorEmail,
                commit.getId());
        contains(pullRef.sourceId(), commit.getId());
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
        long review = review(
                workOf(pullRef), reviewer, "Review words", "e".repeat(40), Instant.parse("2026-10-01T11:00:00Z"));
        var reviewRef = writer.upsert(new ItemRegistration(
                pullRef.workspaceId(), ScmItemEvents.PULL_REQUEST_REVIEW, review, pullRef.itemId()));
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

    private @Nullable NoLongerHolds lapsed(Result result) {
        return resultsNow.lapsed(result.getWorkspaceId(), List.of(result)).get(result.getId());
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

    /** Points the result's one quote at {@code kind}, as a review that never read the change records it. */
    private void citeOnly(Result result, SourceKind kind) {
        // Only admission writes evidence.
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE evidence SET source=? WHERE workspace_id=? AND result_id=?",
                    kind.value(),
                    result.getWorkspaceId(),
                    result.getId());
            jdbc.update(
                    "UPDATE result SET source_kinds=ARRAY[CAST(? AS text)] WHERE workspace_id=? AND id=?",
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
        commit.setRepositoryId(fixture.repository().id());
        commit.setAuthor(author);
        Long commitId = commits.saveAndFlush(commit).getId();
        contains(pullRef.sourceId(), commitId);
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
                fixture.workspace().getId(), fixture.repository().id());
        var item = writer.upsert(
                new ItemRegistration(fixture.workspace().getId(), ScmItemEvents.ISSUE, parent.id(), holder.itemId()));
        var canonical = sources.pin(item, null).version();
        var scenario = parentScenario(fixture, item);
        var at = Instant.now();
        var current = resultData.result(scenario, ResultOutcome.MET, at, at, canonical.value());
        connectAs(fixture, fixture.repository().nativeId() == 13L ? 14L : 13L);
        assertUnavailable(item, ItemCaptureCode.ITEM_NOT_VISIBLE);

        assertThat(lapsed(current)).isNull();
        assertThat(itemRows.findByIdAndWorkspaceId(item.itemId(), item.workspaceId())
                        .orElseThrow()
                        .getRemovedAt())
                .isNull();
        connectAs(fixture, fixture.repository().nativeId());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRefuseStoredWorkWhileItsConnectionIsDisconnected(IdentityProviderType type) {
        var fixture = fixture(type);
        long workspaceId = fixture.workspace().getId();
        var issue = progressIssue(fixture, 74, null);
        var holder = importRepository(workspaceId, fixture.repository().id());
        var item = writer.upsert(new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issue.id(), holder.itemId()));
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
        var holder = importRepository(workspaceId, fixture.repository().id());
        var item = writer.upsert(new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issue.id(), holder.itemId()));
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
        assertThat(ordered.reachable().subject()).isEqualTo(fixture.repository().path() + "#" + issue.number());

        monitorService.removeRepositoryFromMonitor(
                fixture.workspace().getWorkspaceSlug(),
                WorkspaceTestFixtures.sourceId(fixture.workspace().getId()),
                fixture.repository().path());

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
                .satisfies(project -> assertThat(project.itemId()).isEqualTo(holder.itemId()));
        stoppedProjects.removeStoppedProject(
                workspaceId,
                WorkspaceTestFixtures.sourceId(workspaceId),
                fixture.repository().nativeId(),
                stopped.getFirst().receipt());

        assertThat(itemRows.findByIdAndWorkspaceId(holder.itemId(), workspaceId))
                .hasValueSatisfying(
                        removed -> assertThat(removed.getRemovedAt()).isNotNull());
        assertThat(stored.repository(fixture.repository().id())).isEmpty();
        assertThat(results.findById(result.getId())).isPresent();
        assertThat(feedbackRows.findById(pending.getId()))
                .hasValueSatisfying(kept -> assertThat(kept.getState()).isEqualTo(FeedbackState.READY));
        assertThat(itemRows.findByIdAndWorkspaceId(item.itemId(), workspaceId)).isPresent();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldLapseAResultOnceTheEvidenceHasAnotherLabel(IdentityProviderType type) {
        var setup = progressFixture(type, 110);
        var item = setup.item();
        var before = sources.pin(item, null).version();
        var at = Instant.now().minusSeconds(10);
        var current = resultData.result(setup.scenario(), ResultOutcome.MET, at, at, before.value());
        var place = setup.fixture().repository();
        String tool = place.gitHub() ? "github" : "gitlab";
        long label = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO " + tool + ".label (provider_id, native_id, "
                        + (place.gitHub() ? "repository_id" : "project_id")
                        + ", name, color) VALUES (?, ?, ?, 'triaged', 'abcdef') RETURNING id",
                Long.class,
                place.providerId(),
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                place.id()));
        jdbc.update("INSERT INTO " + tool + ".issue_label (issue_id, label_id) VALUES (?, ?)", item.sourceId(), label);
        assertThat(sources.pin(item, null).version()).isNotEqualTo(before);
        assertThat(lapsed(current)).isEqualTo(NoLongerHolds.WORK_CHANGED);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldDatePullRequestWordsToTheirCaptureWithoutClaimingAdmission(IdentityProviderType type) {
        var fixture = fixture(type);
        var pull = stored(fixture, true, 21, "A bounded change", "The description before the edit.", Instant.now());
        onCommits(pull, "d".repeat(40), "c".repeat(40));
        long pullId = pull.id();
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().id());
        var item = writer.upsert(
                new ItemRegistration(holder.workspaceId(), ScmItemEvents.PULL_REQUEST, pullId, holder.itemId()));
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

        describe(pull, "The description after the edit.");
        assertThatThrownBy(() -> sources.capture(pinned, request))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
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
                connect(workspace.getId(), repository);
            }
        }
        transactions.executeWithoutResult(ignored -> {
            closes(Objects.requireNonNull(pull.sourceId()), issue.id());
            publisher.publishEvent(new ScmDomainEvent.IssueUpdated(
                    payloads().issue(issue.id()), Set.of("title"), progressContext(issueOwner, type)));
        });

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
    void shouldNoLongerHoldTheParentResultAndReviewOnlyRecentProgressWhenASyncFindsAClosedChild(
            IdentityProviderType type, boolean old) {
        var setup = progressFixture(type, 110);
        var item = setup.item();
        var at = Instant.now();
        var version = sources.pin(item, null).version();
        var current = resultData.result(setup.scenario(), ResultOutcome.MET, at, at, version.value());
        change(
                jdbc,
                setup.child(),
                Map.of("closed_at", Timestamp.from(Instant.now().minus(Duration.ofHours(old ? 7 : 1)))));
        updated(setup.child(), Instant.now().minus(Duration.ofHours(old ? 1 : 7)));

        changeChildState(setup.child(), true, foundBySync(setup.fixture(), type), type);

        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT state = 'EXPIRED' FROM review_occasion WHERE workspace_id=? AND item_id=? AND"
                                        + " name=?",
                                Boolean.class,
                                item.workspaceId(),
                                item.itemId(),
                                ScmItemEvents.ISSUE_UPDATED.value()))
                .isEqualTo(old);
        assertThat(lapsed(current)).isEqualTo(NoLongerHolds.WORK_CHANGED);
    }

    @ParameterizedTest
    @CsvSource({"GITHUB, false", "GITHUB, true", "GITLAB, false", "GITLAB, true"})
    void shouldMeasureALinkedIssueByItsOwnUpdateWhenASyncReportsIt(IdentityProviderType type, boolean old) {
        var fixture = fixture(type);
        var issue = progressIssue(fixture, 121, null);
        var pull = recordedPullRequest(fixture);
        updated(issue, Instant.now().minus(Duration.ofHours(old ? 7 : 1)));
        updated(workOf(pull), Instant.now().minus(Duration.ofHours(old ? 1 : 7)));
        closes(Objects.requireNonNull(pull.sourceId()), issue.id());
        transactions.executeWithoutResult(ignored -> {
            publisher.publishEvent(new ScmDomainEvent.IssueUpdated(
                    payloads().issue(issue.id()), Set.of("title"), foundBySync(fixture, type)));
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
            updated(setup.parent(), Instant.now().minus(Duration.ofHours(parentUpdatedHoursAgo)));
            publisher.publishEvent(new ScmDomainEvent.IssueUpdated(
                    payloads().issue(setup.parent().id()),
                    Set.of(ScmItemEvents.ISSUE_PROGRESS_FIELD),
                    Instant.now().minus(Duration.ofHours(expired ? 7 : 0)),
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
                fixture.workspace().getId(), fixture.repository().id());
        var item = writer.upsert(
                new ItemRegistration(fixture.workspace().getId(), ScmItemEvents.ISSUE, parent.id(), holder.itemId()));
        return new ProgressFixture(fixture, parent, child, item, parentScenario(fixture, item));
    }

    private record ProgressFixture(
            Fixture fixture, Work parent, Work child, ItemRef item, ReviewIntegrationData.Scenario scenario) {}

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

    private void changeChildState(Work child, boolean closed, EventContext context, IdentityProviderType type) {
        transactions.executeWithoutResult(ignored -> {
            String state = child.place().gitHub() ? (closed ? "CLOSED" : "OPEN") : (closed ? "closed" : "opened");
            change(jdbc, child, Map.of("state", state));
            if (type == IdentityProviderType.GITHUB) subIssues.invalidateParentCompletionOf(child.id());
            var issue = payloads().issue(child.id());
            publisher.publishEvent(
                    closed
                            ? new ScmDomainEvent.IssueClosed(issue, "completed", context)
                            : new ScmDomainEvent.IssueReopened(issue, context));
        });
    }

    private StoredPayloads payloads() {
        return new StoredPayloads(stored);
    }

    private Work progressIssue(Fixture fixture, int number, @Nullable Work parent) {
        var issue = stored(fixture, false, number, "Tracked work " + number, "The requested work.", Instant.now());
        if (parent != null) change(jdbc, issue, Map.of("parent_issue_id", parent.id()));
        return issue;
    }

    private Work stored(Fixture fixture, boolean change, int number, String title, String body, Instant at) {
        return work(
                jdbc,
                fixture.repository(),
                change,
                number,
                title,
                body,
                fixture.author().getId(),
                at);
    }

    private void onCommits(Work change, String base, @Nullable String head) {
        jdbc.update("UPDATE " + change.table() + " SET base_sha=?, head_sha=? WHERE id=?", base, head, change.id());
    }

    private void describe(Work work, String text) {
        change(jdbc, work, Map.of(work.place().gitHub() ? "body" : "description", text));
    }

    private void updated(Work work, Instant at) {
        change(jdbc, work, Map.of("updated_at", Timestamp.from(at)));
    }

    /** The counts of children that the tool itself gives. */
    private void progress(Work parent, int total, int completed) {
        boolean gitHub = parent.place().gitHub();
        change(
                jdbc,
                parent,
                Map.of(
                        gitHub ? "sub_issues_total" : "child_items_total",
                        total,
                        gitHub ? "sub_issues_completed" : "child_items_closed",
                        completed));
    }

    private void assign(long changeId, User person) {
        jdbc.update(
                "INSERT INTO " + StoredWorkFixtures.workTable(jdbc, changeId) + "_assignee VALUES (?,?)",
                changeId,
                person.getId());
    }

    private void closes(long changeId, long issueId) {
        jdbc.update(
                "INSERT INTO " + StoredWorkFixtures.workTable(jdbc, changeId) + "_closing_issue VALUES (?,?)",
                changeId,
                issueId);
    }

    private void contains(@Nullable Long changeId, Long commitId) {
        String table = StoredWorkFixtures.workTable(jdbc, Objects.requireNonNull(changeId));
        jdbc.update(
                "INSERT INTO " + table + "_commit ("
                        + (table.startsWith("github.") ? "pull_request_id" : "merge_request_id")
                        + ", commit_id) VALUES (?,?)",
                changeId,
                commitId);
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
        var updated = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var pull = stored(fixture, true, 21, "Explain the change", "Why this change is needed.", updated);
        onCommits(pull, "b".repeat(40), "a".repeat(40));
        long pullId = pull.id();
        long workspaceId = fixture.workspace().getId();
        var holder = importRepository(workspaceId, fixture.repository().id());
        var item =
                writer.upsert(new ItemRegistration(workspaceId, ScmItemEvents.PULL_REQUEST, pullId, holder.itemId()));

        confirmPublic(workspaceId);
        var preview = Objects.requireNonNull(
                references.preview(workspaceId, 73L, List.of(item)).get(item.itemId()));
        assertThat(preview.revision()).isEqualTo("a".repeat(40));
        assertThat(preview.lastActivityAt()).isEqualTo(updated);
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
                    .isEqualTo(fixture.repository().path());
            assertThat(repositoryReference.url()).isEqualTo(fixture.repository().url());
            assertThat(named.nativeLabel()).isEqualTo(type == IdentityProviderType.GITHUB ? "#21" : "!21");
            assertThat(named.title()).isEqualTo("Explain the change");
            assertThat(named.url()).isEqualTo(pull.url());
            assertThat(named.place()).isEqualTo(repositoryReference.asPlace());
            assertThat(named.origin().provider()).isEqualTo(type.name());
            assertThat(current.removedAt()).isNull();

            // Another workspace learns nothing about this one's work, not even that it exists.
            assertThat(productReferences.items(elsewhere.workspace().getId(), List.of(item.itemId(), holder.itemId())))
                    .isEmpty();

            // A removed index entry alone proves no deletion on the tool.
            jdbc.queryForList("SELECT item_end(?,?,now())", workspaceId, item.itemId());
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
                    "INSERT INTO item(workspace_id,kind,source_id,parent_id,created_at,source_tool)"
                            + " SELECT workspace_id,'scm.pull_request',?,id,?,source_tool FROM item"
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
        var issue = stored(
                fixture,
                false,
                31,
                "A linked issue",
                "What the change resolves.",
                Instant.parse("2026-10-01T09:00:00Z"));
        var pull = stored(
                fixture,
                true,
                32,
                "A quiet change",
                "Nothing happens on this pull request after its review starts.",
                Instant.parse("2026-10-01T10:00:00Z"));
        onCommits(pull, "f".repeat(40), "e".repeat(40));
        closes(pull.id(), issue.id());
        long author = fixture.author().getId();
        message(jdbc, pull, author, "A general remark", Instant.parse("2026-10-01T11:00:00Z"));
        ItemRef holder = importRepository(
                fixture.workspace().getId(), fixture.repository().id());
        ItemRef pullRef = writer.upsert(
                new ItemRegistration(holder.workspaceId(), ScmItemEvents.PULL_REQUEST, pull.id(), holder.itemId()));
        Set<SourceKind> kinds = Set.of(
                PullRequestContentSource.CORE,
                PullRequestContentSource.COMMENTS,
                PullRequestContentSource.CHECKS,
                GeneralReviewCommentContentSource.KIND,
                ReviewThreadContentSource.KIND,
                LinkedWorkItemContentSource.KIND);
        // A review can start while the discussion sync still runs: the mirror has not read the whole discussion yet.
        String whole = type == IdentityProviderType.GITHUB ? "discussion_read_whole" : "discussions_read_whole";
        if (syncFinishedAfterCapture) change(jdbc, pull, Map.of(whole, false));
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
                new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 0, kinds, "3.4.0", 3, kinds, occasion))) {
            var captured = CapturedSourceFingerprints.of(mapper, evidence);
            assertThat(captured).isNotEmpty();
            // The sync then finishes without finding anything new: the work itself did not change.
            if (syncFinishedAfterCapture) change(jdbc, pull, Map.of(whole, true));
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
            message(jdbc, pull, author, "A later remark", Instant.parse("2026-10-01T12:00:00Z"));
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
     * same rows, so the repository is authorized once: five sources ask for its monitor as often as one does.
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
        assertThat(repositoryAuthorizations(five.sql()))
                .as("repository authorizations of five sources in one snapshot, %s", five.sql())
                .isPositive()
                .isEqualTo(repositoryAuthorizations(one.sql()));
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

    /** The check that the workspace monitors the repository, which each authorization makes. */
    private static long repositoryAuthorizations(List<String> sql) {
        return sql.stream()
                .filter(statement -> statement.contains("github.connected_repository"))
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
                progressIssue(fixture, 42, null).id(),
                pull.parentId()));
        var byColleague = new Fixture(
                fixture.workspace(), fixture.provider(), fixture.repository(), fixture.monitorId(), colleague);
        var colleaguesPull = recordedPullRequest(byColleague, 44);
        var erased = new LinkedHashMap<ItemRef, SourceKind>();
        erased.put(issue, IssueContentSource.CORE);
        erased.put(pull, PullRequestContentSource.CORE);
        erased.put(recordedReview(byColleague, pull), PullRequestContentSource.CORE);
        var ofErased = recordedReview(fixture, colleaguesPull);
        erased.put(ofErased, PullRequestContentSource.CORE);
        var readable = Map.of(
                writer.upsert(new ItemRegistration(
                        workspaceId,
                        ScmItemEvents.ISSUE,
                        progressIssue(byColleague, 43, null).id(),
                        pull.parentId())),
                IssueContentSource.CORE,
                colleaguesPull,
                PullRequestContentSource.CORE);

        boolean gitHub = type == IdentityProviderType.GITHUB;
        assertThat(jdbc.queryForList(
                        "SELECT author_id IS NULL AND authored_text_erased FROM "
                                + StoredWorkFixtures.workTable(gitHub, true)
                                + " WHERE id=?"
                                + " UNION ALL SELECT author_id IS NULL AND authored_text_erased FROM "
                                + StoredWorkFixtures.workTable(gitHub, false) + " WHERE id=?",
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
                            // Without its reviewer, a remark on a line of a merge request is no review any more.
                            refusal -> assertThat(refusal.code())
                                    .isEqualTo(
                                            !gitHub && ref.equals(ofErased)
                                                    ? ItemCaptureCode.ITEM_REMOVED
                                                    : ItemCaptureCode.CONSENT_WITHHELD)));
        });
        readable.forEach((ref, source) -> assertThatCode(() -> sources.capture(
                        sources.pin(ref, null),
                        new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(source), "3.4.0", 3)))
                .as("capture of the colleague's %s", ref.kind())
                .doesNotThrowAnyException());
    }

    private ItemRef recordedReview(Fixture reviewer, ItemRef pull) {
        long review = review(
                workOf(pull),
                reviewer.author(),
                "A remark on the change",
                "e".repeat(40),
                Instant.parse("2026-10-02T10:00:00Z"));
        return writer.upsert(
                new ItemRegistration(pull.workspaceId(), ScmItemEvents.PULL_REQUEST_REVIEW, review, pull.itemId()));
    }

    /** A review of GitHub, or the discussion that GitLab shows for the first remark on a line. */
    private long review(Work change, User reviewer, String body, String commit, Instant at) {
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var time = Timestamp.from(at);
        if (change.place().gitHub())
            return Objects.requireNonNull(jdbc.queryForObject(
                    """
                    INSERT INTO github.review (provider_id, native_id, pull_request_id, author_id, state, is_dismissed,
                        body, commit_id, html_url, submitted_at)
                    VALUES (?, ?, ?, ?, 'COMMENTED', false, ?, ?, ?, ?) RETURNING id
                    """,
                    Long.class,
                    change.place().providerId(),
                    nativeId,
                    change.id(),
                    reviewer.getId(),
                    body,
                    commit,
                    change.url() + "#review",
                    time));
        long discussion = Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO gitlab.discussion (provider_id, native_id, merge_request_id, resolved, created_at)
                VALUES (?, ?, ?, false, ?) RETURNING id
                """, Long.class, change.place().providerId(), "discussion-" + nativeId, change.id(), time));
        jdbc.update(
                """
                INSERT INTO gitlab.note (provider_id, native_id, merge_request_id, discussion_id, author_id, body, web_url,
                    commit_sha, new_path, new_line, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'src/Main.java', 3, ?)
                """,
                change.place().providerId(),
                nativeId,
                change.id(),
                discussion,
                reviewer.getId(),
                body,
                change.url() + "#note_" + nativeId,
                commit,
                time);
        return discussion;
    }

    /** The change behind an item, as a fixture names it. */
    private Work workOf(ItemRef pull) {
        long id = Objects.requireNonNull(pull.sourceId());
        var work = stored.change(id).orElseThrow().work();
        var place = work.repository();
        return new Work(
                new Place(
                        "GITHUB".equals(pull.sourceTool()),
                        place.id(),
                        place.providerId(),
                        place.nativeId(),
                        place.path(),
                        Objects.requireNonNull(place.url())),
                true,
                id,
                Objects.requireNonNull(work.nativeId()),
                work.number(),
                Objects.requireNonNullElse(work.url(), place.url() + "/erased"));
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

        assertThat(contributorQueries.commitLinks(fixture.repository().id(), new String[] {commit.getSha()}))
                .extracting(AddressLink::getSha, AddressLink::getAddress, AddressLink::getUserId)
                .containsExactlyInAnyOrder(
                        tuple(commit.getSha(), "author-" + address, author.getId()),
                        tuple(commit.getSha(), "committer-" + address, committer.getId()),
                        tuple(commit.getSha(), "co-" + address, coAuthor.getId()));
    }

    @Test
    void shouldFindTheMergeRequestsWhoseCommitsNeedAnAuthor() {
        var fixture = fixture(IdentityProviderType.GITLAB);
        long repositoryId = fixture.repository().id();
        long pullId = Objects.requireNonNull(recordedPullRequest(fixture, 41).sourceId());
        recordedPullRequest(fixture, 42);
        var updated = Instant.parse("2026-10-01T10:00:00Z");
        var later = updated.plusSeconds(1);
        jdbc.update("UPDATE gitlab.merge_request SET commits = 1 WHERE id = ?", pullId);
        // A commit that no row links yet: nobody asked for its author.
        assertThat(mergeRequestCommits.findIidsWithUnlinkedAuthors(repositoryId, later, later))
                .containsExactly("41");

        var head = commit(fixture, "c", person(fixture, "author"), null);
        contains(pullId, head.getId());
        assertThat(mergeRequestCommits.findIidsWithUnlinkedAuthors(repositoryId, updated, later))
                .isEmpty();

        // After a force push the link to the replaced commit stays, and the new head has none.
        var pushed = commit(fixture, "a", person(fixture, "second"), null);
        jdbc.update("UPDATE git_commit SET author_id = NULL WHERE id = ?", pushed.getId());
        jdbc.update("UPDATE gitlab.merge_request SET head_sha = ? WHERE id = ?", pushed.getSha(), pullId);
        assertThat(mergeRequestCommits.findIidsWithUnlinkedAuthors(repositoryId, updated, later))
                .containsExactly("41");
        jdbc.update("UPDATE gitlab.merge_request SET head_sha = ? WHERE id = ?", head.getSha(), pullId);

        jdbc.update("UPDATE git_commit SET author_id = NULL WHERE id = ?", head.getId());
        assertThat(mergeRequestCommits.findIidsWithUnlinkedAuthors(repositoryId, updated, updated))
                .isEmpty();
        assertThat(mergeRequestCommits.findIidsWithUnlinkedAuthors(repositoryId, later, later))
                .containsExactly("41");
        jdbc.update("UPDATE gitlab.merge_request SET state = 'closed' WHERE id = ?", pullId);
        assertThat(mergeRequestCommits.findIidsWithUnlinkedAuthors(repositoryId, updated, later))
                .containsExactly("41");
        assertThat(mergeRequestCommits.findIidsWithUnlinkedAuthors(repositoryId, later, later))
                .isEmpty();
        jdbc.update("UPDATE gitlab.merge_request SET state = 'opened', deleted_at = now() WHERE id = ?", pullId);
        assertThat(mergeRequestCommits.findIidsWithUnlinkedAuthors(repositoryId, later, later))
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
        for (var commit : List.of(rebased, own)) contains(pull, commit.getId());

        assertThat(workPeople.usersOf(pull, Part.COMMIT_AUTHOR, Part.COMMITTER))
                .containsExactlyInAnyOrder(author.getId(), committer.getId(), coAuthor.getId(), both.getId());
        assertThat(workPeople.usersOf(pull, Part.COMMIT_AUTHOR))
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
        commit.setRepositoryId(fixture.repository().id());
        if (author != null) commit.setAuthor(author);
        if (committer != null) commit.setCommitter(committer);
        return commits.saveAndFlush(commit);
    }

    private ItemRef recordedPullRequest(Fixture fixture) {
        return recordedPullRequest(fixture, 41);
    }

    private ItemRef recordedPullRequest(Fixture fixture, int number) {
        var pull = stored(
                fixture,
                true,
                number,
                "A change read for its sources",
                "Its record sources are read for freshness.",
                Instant.parse("2026-10-01T10:00:00Z"));
        onCommits(pull, "f".repeat(40), "e".repeat(40));
        ItemRef holder = importRepository(
                fixture.workspace().getId(), fixture.repository().id());
        return writer.upsert(
                new ItemRegistration(holder.workspaceId(), ScmItemEvents.PULL_REQUEST, pull.id(), holder.itemId()));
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
        var repository = place(
                jdbc,
                provider,
                slug + repositoryPath,
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "PUBLIC");
        if (type == IdentityProviderType.GITLAB) WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, repository.id());
        long monitorId = StoredWorkFixtures.connect(
                jdbc, workspace.getId(), WorkspaceTestFixtures.sourceId(workspace.getId()), repository);
        var author = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), slug + "-author", provider));
        return new Fixture(workspace, provider, repository, monitorId, author);
    }

    private record Fixture(
            Workspace workspace, IdentityProvider provider, Place repository, long monitorId, User author) {}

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
