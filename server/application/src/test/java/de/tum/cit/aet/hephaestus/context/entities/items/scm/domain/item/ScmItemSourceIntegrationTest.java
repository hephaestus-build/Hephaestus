package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import static de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckTestFixtures.facts;
import static de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.change;
import static de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.message;
import static de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.place;
import static de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.work;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.longThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.ai.models.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackNotSentException;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemEventRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemMergeTimeQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewStateValue;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople.Part;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPeople;
import de.tum.cit.aet.hephaestus.context.evidence.ReadVersions;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.Commit;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityProvider.Answer;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityResolutionService;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitAccountQuestionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActorRows;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActors;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitCommitAuthors;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitContributorQuery;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitContributorQuery.AddressLink;
import de.tum.cit.aet.hephaestus.context.integrations.git.queries.GitContributorQuery.AddressOwner;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.subissue.GitHubSubIssueSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit.MergeRequestCommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring.GitLabStoppedProjectService;
import de.tum.cit.aet.hephaestus.context.queries.WorkRelationDTO.WorkRelationKind;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.learning.version.PracticeReads;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.learning.version.ReviewOn;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery.FeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.RoleHolder;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.PracticeStandingCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.PracticeStanding;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.ChecksNow;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.PracticeStandingService;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.UnattributedChecks;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.dto.PracticeStandingDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Work;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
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
import java.util.Optional;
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
import org.junit.jupiter.api.BeforeEach;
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

class ScmItemSourceIntegrationTest extends BaseIntegrationTest {
    @BeforeEach
    void callInTheNamedWorkspace() {
        sources = fixtureSql.asWorkspaceCaller(sources);
        mergeTimes = fixtureSql.asWorkspaceCaller(mergeTimes);
        resultsNow = fixtureSql.asWorkspaceCaller(resultsNow);
        authorization = fixtureSql.asWorkspaceCaller(authorization);
        visibility = fixtureSql.asWorkspaceCaller(visibility);
        references = fixtureSql.asWorkspaceCaller(references);
        monitored = fixtureSql.asWorkspaceCaller(monitored);
        sourceAccess = fixtureSql.asWorkspaceCaller(sourceAccess);
        productItems = fixtureSql.asWorkspaceCaller(productItems);
        productReferences = fixtureSql.asWorkspaceCaller(productReferences);
    }

    @Autowired
    private ReviewIntegrationData checkData;

    @Autowired
    private CheckRepository checks;

    @Autowired
    private ItemRepository itemRows;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private ChecksNow resultsNow;

    @Autowired
    private ScmItemService sources;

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
    private ProviderUserRepository users;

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
    private GitActors contributors;

    @Autowired
    private GitContributorQuery contributorQueries;

    @Autowired
    private WorkPeople workPeople;

    @Autowired
    @FixtureSql.Rows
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
    private PersonDataService personData;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private UnattributedChecks unattributed;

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
        var orphan = WorkFixtures.supply(
                workspaceId,
                WorkspaceTestFixtures.sourceId(workspaceId),
                new ItemKind(
                        fixture.repository().gitHub() ? ItemKind.GITHUB_PULL_REQUEST : ItemKind.GITLAB_MERGE_REQUEST),
                "1",
                null);
        assertThat(writer.parentId(orphan)).isEmpty();

        for (var audience : SourceReadAudience.values())
            assertThat(sourceAccess.permits(orphan, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW, audience))
                    .as(audience.name())
                    .isFalse();
        assertThatThrownBy(() -> pin(orphan, null)).isInstanceOf(ItemCaptureException.class);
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
            issues.add(StoredWorkFixtures.selectWork(
                    workspace, root.itemId(), progressIssue(fixture, i, null).id()));
        assertThat(references.references(workspace, 73L, issues)).isEmpty();
        confirmPublic(workspace);
        var small = OrganizationJobs.workspace(workspace)
                .call(() -> reads.measure(() -> references.references(workspace, 73L, List.of(issues.getFirst()))));
        var large = OrganizationJobs.workspace(workspace)
                .call(() -> reads.measure(() -> references.references(workspace, 73L, issues)));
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
        long pullId = StoredWorkFixtures.mirrorId(pull);
        var issue = progressIssue(fixture, 74, null);
        long issueId = issue.id();
        var target =
                StoredWorkFixtures.selectWork(workspace, writer.parentId(pull).orElseThrow(), issueId);
        confirmPublic(workspace);
        OrganizationJobs.workspace(workspace).run(() -> {
            var names = references.references(workspace, 73L, List.of(pull, target));
            var change = (ProviderReference.Visible) Objects.requireNonNull(names.get(pull.itemId()));
            var task = (ProviderReference.Visible) Objects.requireNonNull(names.get(target.itemId()));
            Map<Long, ProviderReference> requested = Map.of(pullId, change, issueId, task);
            assertThat(linked.resolve(workspace, 73L, requested))
                    .containsEntry(pullId, new ScmLinkedWork.Resolved(pull.itemId(), false));
            StoredWorkFixtures.closes(workspace, pullId, issueId);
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
            assertThat(WorkFixtures.withdraw(
                            target.workspaceId(), Objects.requireNonNull(target.connectionId()), target.itemId()))
                    .isTrue();
            assertThat(linked.related(pull, 73L, change, "e".repeat(40), 10)).isEmpty();
            assertThat(linked.resolve(workspace, 73L, requested))
                    .containsExactlyEntriesOf(Map.of(pullId, new ScmLinkedWork.Resolved(pull.itemId(), false)));
        });
    }

    @Test
    void shouldWithholdAConfidentialIssueInsteadOfReportingItsRemoval() {
        var fixture = fixture(IdentityProviderType.GITLAB);
        long workspace = fixture.workspace().getId();
        var issue = progressIssue(fixture, 130, null);
        var root = importRepository(workspace, fixture.repository().id());
        var item = StoredWorkFixtures.selectWork(workspace, root.itemId(), issue.id());
        confirmPublic(workspace);
        assertThat(references.references(workspace, 73L, List.of(item))).containsKey(item.itemId());
        change(jdbc, issue, Map.of("confidential", true, "deleted_at", Timestamp.from(Instant.now())));
        assertThat(references.references(workspace, 73L, List.of(item))).isEmpty();
    }

    private ItemRef importRepository(long workspace, long repository) {
        return StoredWorkFixtures.selectPlace(workspace, WorkspaceTestFixtures.sourceId(workspace), repository);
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
        var item = StoredWorkFixtures.selectPlace(workspaceId, first, repository.id());
        assertThat(repository.select(workspaceId, second).itemId()).isEqualTo(item.itemId());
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
        var previous = StoredWorkFixtures.selectPlace(
                id, WorkspaceTestFixtures.sourceId(id), fixture.repository().id());
        confirmPublic(id);
        assertThat(references.references(id, 73L, List.of(previous))).containsOnlyKeys(previous.itemId());

        var ended = connections.findActive(id, IntegrationKind.GITLAB).orElseThrow();
        ConnectionFixtures.reachState(ended, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(ended);
        WorkspaceTestFixtures.connectGitLab(
                connections, workspace, fixture.provider().getServerUrl());
        long replacement = WorkspaceTestFixtures.sourceId(id);
        WorkFixtures.registerServer(id, replacement);
        jdbc.update("""
            UPDATE gitlab.connected_project SET connection_id=?, proof_connection_id=NULL,
                proof_access_generation=NULL, public_observation_at=NULL, repository_visibility_confirmed_at=NULL
            WHERE workspace_id=?
            """, replacement, id);
        confirmPublic(id);
        var current = StoredWorkFixtures.selectPlace(
                id, replacement, fixture.repository().id());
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
                        new ItemRef(foreign.getId(), root.itemId(), root.kind(), null),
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
        var otherWorkspace = connectedWorkspace(type, otherProvider.getServerUrl(), "peer-" + UUID.randomUUID());
        connect(otherWorkspace.getId(), other);
        var selected = importRepository(otherWorkspace.getId(), other.id());
        var otherItem = new ItemRef(workspaceId, selected.itemId(), selected.kind(), selected.connectionId());
        assertThat(monitored.repositories(workspaceId)).containsOnlyKeys(root.itemId());
        assertThat(sourceAccess.permits(otherItem, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        connectAs(fixture, fixture.repository().nativeId() == 13L ? 14L : 13L);
        assertThat(monitored.repositories(workspaceId)).isEmpty();
        assertThat(sourceAccess.permits(root, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        connectAs(fixture, fixture.repository().nativeId());
        WorkFixtures.withdraw(root.workspaceId(), Objects.requireNonNull(root.connectionId()), root.itemId());
        assertThat(monitored.repositories(workspaceId)).isEmpty();
        assertThat(sourceAccess.permits(root, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                .isFalse();
        fixture.repository().select(workspaceId, WorkspaceTestFixtures.sourceId(workspaceId));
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
        assign(pull, fixture.author());
        assign(pull, secondAssignee);
        StoredWorkFixtures.closes(fixture.workspace().getId(), pull.id(), issue.id());
        ItemRef holder = importRepository(
                fixture.workspace().getId(), fixture.repository().id());
        ItemRef issueRef = StoredWorkFixtures.selectWork(holder.workspaceId(), holder.itemId(), issue.id());
        ItemRef pullRef = StoredWorkFixtures.selectWork(holder.workspaceId(), holder.itemId(), pull.id());
        var issueSnapshot = pin(issueRef, null);
        var pullSnapshot = pin(pullRef, null);
        // The stored-work version is the pinned one, with the issue's discussion and the closing-issue context.
        assertThat(currentVersion(issueRef)).contains(issueSnapshot.version());
        assertThat(currentVersion(pullRef)).contains(pullSnapshot.version());
        assertThat(issueSnapshot.label().noun()).isEqualTo("issue");
        assertThat(issueSnapshot.label().label()).isEqualTo("#7");
        assertThat(pullSnapshot.label().label()).isEqualTo(type == IdentityProviderType.GITLAB ? "!7" : "#8");
        assertThat(issueSnapshot.state()).doesNotContainKey("baseBranch");
        assertThat(pullSnapshot.state()).containsEntry("baseBranch", "main");
        // Practices match reviewOn.state against these keys, so every declared dimension carries a declared value.
        assertThat(pullSnapshot.state()).containsEntry("state", "OPEN").containsEntry("draftStatus", "NOT_DRAFT");
        assertPublishesDeclaredState(issueSnapshot);
        assertPublishesDeclaredState(pullSnapshot);
        assertPublishesDeclaredState(pin(pullRef, null));
        assertThat(pullSnapshot.label().noun())
                .isEqualTo(type == IdentityProviderType.GITLAB ? "merge request" : "pull request");
        assertThat(pullSnapshot.roles()).anySatisfy(role -> {
            assertThat(role.role()).isEqualTo(AboutRole.AUTHOR);
            assertThat(role.identity().serverId()).isEqualTo(fixture.provider().getId());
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
        var wrongKind = WorkFixtures.supply(
                holder.workspaceId(),
                Objects.requireNonNull(holder.connectionId()),
                issueRef.kind(),
                Long.toString(pull.nativeId()),
                holder.itemId());
        assertNotVisible(() -> pin(wrongKind, null));
        var otherFixture = fixture(type);
        connect(otherFixture.workspace().getId(), fixture.repository());
        var otherRoot = importRepository(
                otherFixture.workspace().getId(), otherFixture.repository().id());
        var wrongIssueParent = StoredWorkFixtures.selectWork(otherRoot.workspaceId(), otherRoot.itemId(), issue.id());
        var wrongPullParent = StoredWorkFixtures.selectWork(otherRoot.workspaceId(), otherRoot.itemId(), pull.id());
        var items = new ArrayList<>(List.of(issueRef, pullRef));
        var wrongParents = new ArrayList<>(List.of(wrongIssueParent, wrongPullParent));
        Instant mergedAt = Instant.parse("2026-10-14T10:00:00Z");
        var expectedMerged = new LinkedHashMap<Long, Instant>();
        expectedMerged.put(pullRef.itemId(), mergedAt);
        @Nullable Long review = null;
        if (type == IdentityProviderType.GITHUB) {
            review = review(pull, person(fixture, "reviewer"), "Review words", "a".repeat(40), Instant.now());
            var reviewRef = StoredWorkFixtures.selectReview(holder.workspaceId(), pullRef.itemId(), review);
            var reviewSnapshot = pin(reviewRef, null);
            assertThat(reviewSnapshot.roles()).extracting(RoleHolder::role).containsExactly(AboutRole.REVIEWER);
            var second = connectedWorkspace(type, fixture.provider().getServerUrl(), "second-" + UUID.randomUUID());
            connect(second.getId(), fixture.repository());
            var submission = payloads().review(review);
            for (long workspaceId : List.of(holder.workspaceId(), second.getId())) {
                var context = new EventContext(
                        UUID.randomUUID(),
                        Instant.now().truncatedTo(ChronoUnit.MICROS),
                        workspaceId,
                        null,
                        DataSource.WEBHOOK,
                        "submitted",
                        UUID.randomUUID().toString(),
                        type,
                        fixture.author().getId());
                var submitted = new ScmDomainEvent.ReviewSubmitted(submission, context);
                publish(submitted);
                publish(submitted);
                var repositoryItem =
                        importRepository(workspaceId, fixture.repository().id());
                var parent = StoredWorkFixtures.selectWork(workspaceId, repositoryItem.itemId(), pull.id());
                var child = StoredWorkFixtures.selectReview(workspaceId, parent.itemId(), review);
                var event = events.findByWorkspaceIdAndItemIdAndNameAndItemVersionAndPartTypeAndPartKey(
                                workspaceId,
                                child.itemId(),
                                ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED.value(),
                                pin(child, null).version().value(),
                                null,
                                null)
                        .orElseThrow();
                assertThat(event.getActorUserId()).isEqualTo(fixture.author().getId());
                assertThat(event.getRequestedById()).isNull();
                assertThat(event.getOccurredAt()).isEqualTo(submission.submittedAt());
            }
            assertThat(reviewSnapshot.state()).containsEntry("baseBranch", "main");
            assertThat(currentVersion(reviewRef)).contains(reviewSnapshot.version());
            items.add(reviewRef);
            expectedMerged.put(reviewRef.itemId(), mergedAt);
            wrongParents.add(
                    StoredWorkFixtures.selectReview(otherRoot.workspaceId(), wrongPullParent.itemId(), review));
        }
        assertThat(sources.labels(otherRoot.workspaceId(), wrongParents)).isEmpty();
        for (var misparented : wrongParents) {
            assertThatThrownBy(() -> pin(misparented, null))
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
            assertThat(sourceAccess.permits(misparented, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW))
                    .isFalse();
        }
        assertThat(mergeTimes.mergedAt(holder.workspaceId(), items)).isEmpty();
        change(jdbc, pull, Map.of("merged_at", Timestamp.from(mergedAt)));
        assertThat(mergeTimes.mergedAt(holder.workspaceId(), items)).containsExactlyInAnyOrderEntriesOf(expectedMerged);
        assertThatThrownBy(() -> mergeTimes.mergedAt(holder.workspaceId() + 1, List.of(pullRef)))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
        jdbc.update("UPDATE " + pull.table() + " SET merged_at=? WHERE id=?", null, pull.id());
        assertThat(mergeTimes.mergedAt(holder.workspaceId(), items)).isEmpty();
        change(jdbc, pull, Map.of("merged_at", Timestamp.from(mergedAt)));
        connectAs(fixture, fixture.repository().nativeId() == 13L ? 14L : 13L);
        assertThatThrownBy(() -> mergeTimes.mergedAt(holder.workspaceId(), List.of(pullRef)))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
        connectAs(fixture, fixture.repository().nativeId());
        WorkFixtures.withdraw(pullRef.workspaceId(), Objects.requireNonNull(pullRef.connectionId()), pullRef.itemId());
        assertNotVisible(() -> mergeTimes.mergedAt(holder.workspaceId(), items));
        assertThat(pull.select(holder.workspaceId(), holder.connectionId())).isEqualTo(pullRef);
        if (review != null) StoredWorkFixtures.selectReview(holder.workspaceId(), pullRef.itemId(), review);
        assertThat(mergeTimes.mergedAt(holder.workspaceId(), items)).containsExactlyInAnyOrderEntriesOf(expectedMerged);
        var missingTiming = WorkFixtures.supply(
                holder.workspaceId(),
                holder.connectionId(),
                pullRef.kind(),
                Long.toString(Long.MAX_VALUE - 1),
                holder.itemId());
        assertThat(mergeTimes.mergedAt(holder.workspaceId(), List.of(missingTiming, pullRef)))
                .as("work without merge facts keeps an unknown merge time, and the other work keeps its own")
                .containsExactlyEntriesOf(Map.of(pullRef.itemId(), mergedAt));

        change(jdbc, pull, Map.of("base_sha", "c".repeat(40)));
        assertThat(pin(pullRef, null).version()).isNotEqualTo(pullSnapshot.version());
        assertThatThrownBy(() -> pin(pullRef, pullSnapshot.version()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        e -> assertThat(e.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
        var foreign = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("foreign-" + UUID.randomUUID()));
        var spoof = new ItemRef(foreign.getId(), issueRef.itemId(), issueRef.kind(), null);
        assertUnavailable(spoof, ItemCaptureCode.ITEM_NOT_VISIBLE);
        WorkFixtures.withdraw(
                issueRef.workspaceId(), Objects.requireNonNull(issueRef.connectionId()), issueRef.itemId());
        assertNotVisible(() -> sources.labels(holder.workspaceId(), List.of(issueRef)));
        assertThat(OrganizationJobs.workspace(holder.workspaceId())
                        .call(() -> itemAccess.labels(holder.workspaceId(), List.of(issueRef.itemId()))))
                .isEmpty();
        // The index removal does not prove a deletion: a withdrawn repository's work leaves the index too.
        assertUnavailable(issueRef, ItemCaptureCode.ITEM_NOT_VISIBLE);
        issue.select(holder.workspaceId(), holder.connectionId());
        StoredWorkFixtures.closes(holder.workspaceId(), pull.id(), issue.id());
        assertThat(pin(issueRef, null).item()).isEqualTo(issueRef);

        // It follows the pinned version through a base change, a closing-issue edit and a description-only edit.
        var rebased = pin(pullRef, null).version();
        assertThat(currentVersion(pullRef)).contains(rebased);
        describe(issue, "A changed issue body");
        var relinked = pin(pullRef, null).version();
        assertThat(relinked).isNotEqualTo(rebased);
        assertThat(currentVersion(pullRef)).contains(relinked);
        assertThat(currentVersion(issueRef)).contains(pin(issueRef, null).version());
        describe(pull, "A changed description");
        var described = pin(pullRef, null).version();
        assertThat(described).isNotEqualTo(relinked);
        assertThat(currentVersion(pullRef)).contains(described);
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
                StoredWorkFixtures.selectWork(holder.workspaceId(), holder.itemId(), issueId),
                "A titled issue",
                StoredWorkFixtures.selectWork(holder.workspaceId(), holder.itemId(), pullId),
                "A titled pull request");
        for (var work : titledWork.entrySet()) {
            ItemRef ref = work.getKey();
            long source = StoredWorkFixtures.mirrorId(ref);
            String table = StoredWorkFixtures.workTable(
                    type == IdentityProviderType.GITHUB, ref.kind().isChange());
            var titled = new ProductItemQuery.CurrentWorkVersion.Known(
                    pin(ref, null).version().value());
            assertThat(OrganizationJobs.workspace(ref.workspaceId())
                            .call(() -> productItems.currentWorkVersion(ref.workspaceId(), ref.itemId())))
                    .isEqualTo(titled);
            for (var missing : Arrays.<@Nullable String>asList(null, "   ")) {
                jdbc.update("UPDATE " + table + " SET title=? WHERE id=?", missing, source);
                assertThatThrownBy(() -> currentVersion(ref))
                        .isInstanceOfSatisfying(
                                ItemCaptureException.class,
                                failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
                assertThat(OrganizationJobs.workspace(ref.workspaceId())
                                .call(() -> productItems.currentWorkVersion(ref.workspaceId(), ref.itemId())))
                        .isEqualTo(ProductItemQuery.CurrentWorkVersion.Unknown.INSTANCE);
            }
            jdbc.update("UPDATE " + table + " SET title=? WHERE id=?", work.getValue(), source);
            assertThat(OrganizationJobs.workspace(ref.workspaceId())
                            .call(() -> productItems.currentWorkVersion(ref.workspaceId(), ref.itemId())))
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
        publish(headless);
        publish(headless);
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().id());
        var item = StoredWorkFixtures.selectWork(fixture.workspace().getId(), holder.itemId(), pull.id());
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
        var captured = pin(item, null).version();
        String opened = (type == IdentityProviderType.GITHUB
                        ? ScmItemEvents.PULL_REQUEST_OPENED
                        : ScmItemEvents.MERGE_REQUEST_OPENED)
                .value();
        var event = new ScmDomainEvent.PullRequestCreated(payloads().change(pullId), context);
        publish(event);
        publish(event);
        assertThat(jdbc.queryForList(
                        "SELECT name || '|' || COALESCE(item_version, 'none') || '|' || found_by FROM item_event"
                                + " WHERE workspace_id=? AND item_id=?",
                        String.class,
                        item.workspaceId(),
                        item.itemId()))
                .containsExactlyInAnyOrder(opened + "|none|SYNC", opened + "|" + captured.value() + "|SYNC");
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
        var item = StoredWorkFixtures.selectWork(fixture.workspace().getId(), holder.itemId(), parent.id());
        var originalSnapshot = pin(item, null);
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

        var closed = pin(item, null).version();
        assertThat(closed).isNotEqualTo(original);
        assertThatThrownBy(() -> pin(item, original))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
        assertThat(jdbc.queryForList(
                        "SELECT item_version || '|' || found_by FROM item_event WHERE workspace_id=? AND item_id=? AND"
                                + " name=?",
                        String.class,
                        item.workspaceId(),
                        item.itemId(),
                        (type == IdentityProviderType.GITHUB
                                        ? ScmItemEvents.ISSUE_UPDATED
                                        : ScmItemEvents.WORK_ITEM_UPDATED)
                                .value()))
                .containsExactly(closed.value() + "|WEBHOOK");
        assertThat(jdbc.queryForList(
                        "SELECT id FROM item_event WHERE workspace_id=?",
                        UUID.class,
                        unrelated.workspace().getId()))
                .isEmpty();

        changeChildState(child, false, context, type);

        var reopened = pin(item, null).version();
        assertThat(reopened).isNotEqualTo(closed);
        if (type == IdentityProviderType.GITLAB) assertThat(reopened).isEqualTo(original);
        assertThatThrownBy(() -> pin(item, closed))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
        assertThat(jdbc.queryForList(
                        "SELECT item_version FROM item_event WHERE workspace_id=? AND item_id=? AND name=?",
                        String.class,
                        item.workspaceId(),
                        item.itemId(),
                        (type == IdentityProviderType.GITHUB
                                        ? ScmItemEvents.ISSUE_UPDATED
                                        : ScmItemEvents.WORK_ITEM_UPDATED)
                                .value()))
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
        var item = StoredWorkFixtures.selectWork(fixture.workspace().getId(), holder.itemId(), parent.id());
        var unknown = pin(item, null).version();
        change(jdbc, parent, Map.of("last_sync_at", Timestamp.from(Instant.now())));
        assertThat(pin(item, null).version()).isEqualTo(unknown);
        progress(parent, 2, 0);
        var before = pin(item, null).version();
        assertThat(before).isNotEqualTo(unknown);
        progress(parent, 2, 1);
        assertThat(pin(item, null).version()).isNotEqualTo(before);
        assertThatThrownBy(() -> pin(item, before)).isInstanceOf(ItemCaptureException.class);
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
        var item = StoredWorkFixtures.selectWork(fixture.workspace().getId(), holder.itemId(), parent.id());
        var scenario = parentScenario(fixture, item);
        var prior =
                checkData.check(scenario, CheckOutcome.NOT_MET, Instant.now().minusSeconds(30));
        var closedContext = progressContext(fixture, type);
        changeChildState(child, true, closedContext, type);
        assertThat(lapsed(prior)).isEqualTo(NoLongerHolds.WORK_CHANGED);
        var closedCheck =
                checkData.check(scenario, CheckOutcome.MET, Instant.now().minusSeconds(1));
        changeChildState(child, false, progressContext(fixture, type), type);
        assertThat(lapsed(closedCheck)).isEqualTo(NoLongerHolds.WORK_CHANGED);
    }

    @Test
    void shouldKeepPartialChildInventoryAsALowerBoundAfterAChildCloses() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var parent = progressIssue(fixture, 50, null);
        var child = progressIssue(fixture, 51, parent);
        progress(parent, 3, 0);
        var holder = importRepository(
                fixture.workspace().getId(), fixture.repository().id());
        StoredWorkFixtures.selectWork(fixture.workspace().getId(), holder.itemId(), parent.id());
        changeChildState(
                child, true, progressContext(fixture, IdentityProviderType.GITHUB), IdentityProviderType.GITHUB);
        assertThat(jdbc.queryForObject(
                        "SELECT sub_issues_total = 3 AND sub_issues_completed IS NULL FROM github.issue WHERE id=?",
                        Boolean.class,
                        parent.id()))
                .isTrue();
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
        var item = StoredWorkFixtures.selectWork(fixture.workspace().getId(), holder.itemId(), parent.id());
        var scenario = parentScenario(fixture, item);
        changeChildState(child, true, progressContext(fixture, type), type);
        var closedVersion = pin(item, null).version();
        changeChildState(child, false, progressContext(fixture, type), type);
        var reopenedVersion = pin(item, null).version();
        assertThat(reopenedVersion).isNotEqualTo(closedVersion);
        var at = Instant.now();
        var reopened = checkData.check(scenario, CheckOutcome.MET, at, at, reopenedVersion.value());
        recordCurrentIssue(reopened, item);
        assertThat(OrganizationJobs.workspace(item.workspaceId())
                        .call(() -> checks.forDevelopersSince(
                                item.workspaceId(), List.of(scenario.account().getId()), Instant.EPOCH, true)))
                .extracting(row -> row.id())
                .containsExactly(reopened.getId());

        changeChildState(child, true, progressContext(fixture, type), type);

        assertThat(pin(item, null).version()).isEqualTo(closedVersion);
        assertThat(OrganizationJobs.workspace(item.workspaceId())
                        .call(() -> checks.forDevelopersSince(
                                item.workspaceId(), List.of(scenario.account().getId()), Instant.EPOCH, true)))
                .isEmpty();
        assertThat(lapsed(reopened)).isEqualTo(NoLongerHolds.WORK_CHANGED);
    }

    @Autowired
    private CheckSourceAuthorization authorization;

    @Autowired
    private CheckVisibilityPolicy visibility;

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
        var item = StoredWorkFixtures.selectWork(workspaceId, holder.itemId(), issue.id());
        var scenario = parentScenario(fixture, item);
        long developer = Objects.requireNonNull(scenario.account().getId());
        var start = Instant.now().minus(1, ChronoUnit.HOURS);
        List<ReviewCheck> recorded = new ArrayList<>();
        Runnable more = () -> {
            for (int index = 0; index < 3; index++) {
                var at = start.plusSeconds(60L * recorded.size());
                var check = checkData.check(
                        scenario, recorded.size() % 3 == 0 ? CheckOutcome.NOT_MET : CheckOutcome.MET, at);
                recorded.add(check);
                retainCompleteCustody(check);
            }
        };
        Supplier<Long> cost = () -> {
            var read = OrganizationJobs.workspace(workspaceId)
                    .call(() -> reads.measure(() -> standings
                            .getStandingSnapshots(workspaceId, developer, List.of(Instant.now()))
                            .getFirst()));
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
                refs.add(StoredWorkFixtures.selectWork(workspaceId, holder.itemId(), issue.id()));
            }
        };
        var purpose = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;
        var audience = SourceReadAudience.PROCESSING;
        Supplier<Long> cost = () -> {
            var read = OrganizationJobs.workspace(workspaceId)
                    .call(() ->
                            reads.measure(() -> sourceAccess.prepareChecks(refs, purpose, audience).entrySet().stream()
                                    .collect(Collectors.toMap(
                                            entry -> entry.getKey().itemId(),
                                            entry -> entry.getValue().getAsBoolean()))));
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
        var transferred = OrganizationJobs.workspace(workspaceId)
                .call(() -> reads.measure(() -> {
                    var checks = sourceAccess.prepareChecks(refs, purpose, audience);
                    assertThat(Objects.requireNonNull(checks.get(refs.getFirst()))
                                    .getAsBoolean())
                            .isTrue();
                    long laterId = StoredWorkFixtures.mirrorId(later);
                    CompletableFuture.runAsync(OrganizationJobs.capture(() -> jdbc.update(
                                    "UPDATE " + StoredWorkFixtures.workTable(type == IdentityProviderType.GITHUB, false)
                                            + " SET deleted_at = ? WHERE id = ?",
                                    Timestamp.from(Instant.now()),
                                    laterId)))
                            .join();
                    return Objects.requireNonNull(checks.get(later)).getAsBoolean();
                }));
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
        var ref = StoredWorkFixtures.selectWork(workspaceId, holder.itemId(), issue.id());
        var purpose = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;
        var snapshot = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        // measure() reads in a READ COMMITTED transaction of its own; a page read's snapshot starts its own.
        snapshot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        var once = OrganizationJobs.workspace(workspaceId)
                .call(() -> reads.measure(
                        () -> Objects.requireNonNull(snapshot.execute(status -> sourceAccess.permits(ref, purpose)))));
        var twice = OrganizationJobs.workspace(workspaceId)
                .call(() -> reads.measure(() -> Objects.requireNonNull(snapshot.execute(status -> {
                    assertThat(sourceAccess.permits(ref, purpose)).isTrue();
                    return sourceAccess.permits(ref, purpose);
                }))));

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
        var holder = StoredWorkFixtures.selectPlace(
                workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), repository.id());
        var firstWork = progressIssue(fixture, 310, null);
        var nextWork = progressIssue(fixture, 311, null);
        var firstItem = StoredWorkFixtures.selectWork(workspaceId, holder.itemId(), firstWork.id());
        var nextItem = StoredWorkFixtures.selectWork(workspaceId, holder.itemId(), nextWork.id());
        var at = Instant.now();
        var first = checkData.check(parentScenario(fixture, firstItem), CheckOutcome.MET, at);
        var next = checkData.check(parentScenario(fixture, nextItem), CheckOutcome.MET, at);
        retainCompleteCustody(first);
        retainCompleteCustody(next);

        var other = connectedWorkspace(type, fixture.provider().getServerUrl(), "still-monitors-" + UUID.randomUUID());
        connect(other.getId(), repository);
        doAnswer(call -> {
                    var work = call.callRealMethod();
                    // Authorization already accepted the first check's repository. Revoke access before the next
                    // check.
                    CompletableFuture.runAsync(OrganizationJobs.capture(() -> disconnect(fixture)))
                            .join();
                    return work;
                })
                .when(itemAccess)
                .work(firstItem.kind(), firstWork.id());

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
     * the checks it checks after the withdrawal, so the page shows one state, the one at its start, never some checks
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
        var holder = StoredWorkFixtures.selectPlace(
                workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), repository.id());
        var firstWork = progressIssue(fixture, 320, null);
        var nextWork = progressIssue(fixture, 321, null);
        var firstItem = StoredWorkFixtures.selectWork(workspaceId, holder.itemId(), firstWork.id());
        var nextItem = StoredWorkFixtures.selectWork(workspaceId, holder.itemId(), nextWork.id());
        var scenario = parentScenario(fixture, firstItem);
        var onNext = new ReviewIntegrationData.Scenario(
                scenario.workspace(),
                scenario.account(),
                scenario.practice(),
                WorkFixtures.item(itemRows, workspaceId, nextItem.itemId()).orElseThrow());
        var at = Instant.now().minus(1, ChronoUnit.HOURS);
        recordCurrentIssue(checkData.check(scenario, CheckOutcome.MET, at), firstItem);
        recordCurrentIssue(checkData.check(onNext, CheckOutcome.MET, at.plusSeconds(1)), nextItem);
        long first = firstWork.id();
        long next = nextWork.id();
        var withdrawn = new AtomicBoolean();
        doAnswer(call -> {
                    var work = call.callRealMethod();
                    // Whichever work the read checks first, the other is checked after the withdrawal commits.
                    if (withdrawn.compareAndSet(false, true))
                        CompletableFuture.runAsync(OrganizationJobs.capture(() -> disconnect(fixture)))
                                .join();
                    return work;
                })
                .when(itemAccess)
                .work(eq(firstItem.kind()), longThat(id -> id == first || id == next));
        String slug = scenario.practice().getSlug();
        var developer = Jwt.withTokenValue("one-snapshot")
                .header("alg", "none")
                .subject(String.valueOf(scenario.account().getId()))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(developer));
        try {
            var during = strengths(
                    OrganizationJobs.workspace(workspaceId)
                            .call(() -> standings.getStandings(workspaceId, QuoteAccess.CLOSED)),
                    slug);
            assertThat(withdrawn).isTrue();
            var after = strengths(
                    OrganizationJobs.workspace(workspaceId)
                            .call(() -> standings.getStandings(workspaceId, QuoteAccess.CLOSED)),
                    slug);

            assertThat(during).as("both works, read as of the read's start").hasSize(2);
            assertThat(after).as("the next read, after the withdrawal").isEmpty();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static List<PracticeStandingCheckDTO> strengths(List<PracticeStandingDTO> standings, String slug) {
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
        var ref = StoredWorkFixtures.selectWork(workspaceId, holder.itemId(), issue.id());
        var purpose = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;
        var readCommitted = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        readCommitted.setReadOnly(true);

        var verdicts = OrganizationJobs.workspace(ref.workspaceId())
                .call(() -> readCommitted.execute(status -> {
                    boolean before = sourceAccess.permits(ref, purpose);
                    CompletableFuture.runAsync(OrganizationJobs.capture(() -> jdbc.update(
                                    "UPDATE github.issue SET deleted_at = ? WHERE id = ?",
                                    Timestamp.from(Instant.now()),
                                    issue.id())))
                            .join();
                    return List.of(before, sourceAccess.permits(ref, purpose));
                }));

        assertThat(verdicts).containsExactly(true, false);
    }

    @MockitoSpyBean
    private ReadVersions versions;

    /** These checks have no workflow run. Their only input is the issue at the version the test recorded. */
    private void recordCurrentIssue(ReviewCheck check, ItemRef item) {
        retainCompleteCustody(check);
        var recorded = currentVersion(item).orElseThrow();
        assertThat(check.getRevision()).isEqualTo(recorded.value());
        doAnswer(_ -> currentVersion(item).filter(recorded::equals).isPresent()
                        ? ReadVersions.State.SAME
                        : ReadVersions.State.CHANGED)
                .when(versions)
                .compare(any(), eq(check.getId()), eq(item.itemId()), eq(recorded));
    }

    private void retainCompleteCustody(ReviewCheck check) {
        retainCustody(check);
    }

    private void retainCustody(ReviewCheck check, PersonCopyIdentity... copied) {
        OrganizationJobs.workspace(check.getWorkspaceId())
                .run(() -> checkData.recordCustody(
                        check, new HistoryCustody(true, false, List.of(copied), List.of(), List.of())));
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
        var item = StoredWorkFixtures.selectWork(workspaceId, holder.itemId(), issue.id());
        var scenario = parentScenario(fixture, item);
        var recorded =
                checkData.check(scenario, CheckOutcome.NOT_MET, Instant.now().minusSeconds(30));
        retainCompleteCustody(recorded);
        // The issue's author is another member, who chose No AI; the developer did not.
        var author = checkData.member(workspaceId);
        var identity = new Identity();
        identity.setAccount(author);
        identity.setServerId(Objects.requireNonNull(fixture.provider().getId()));
        identity.setProviderUserKey(String.valueOf(fixture.author().getNativeId()));
        identityRows.saveAndFlush(identity);
        jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", author.getId());
        var row = checks.findByIdAndWorkspaceId(recorded.getId(), workspaceId).orElseThrow();

        for (var purpose : SourceUsePurpose.values()) {
            assertThat(sourceAccess.permits(item, purpose)).isFalse();
            assertThat(authorization.permits(workspaceId, row.getId(), purpose)).isFalse();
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
        long pullId = StoredWorkFixtures.mirrorId(pullRef);
        var refusing = memberWithNoAi(fixture);
        jdbc.update(
                type == IdentityProviderType.GITHUB
                        ? "UPDATE github.pull_request SET merged_by_id=? WHERE id=?"
                        : "UPDATE gitlab.merge_request SET merge_user_id=? WHERE id=?",
                refusing.getId(),
                pullId);
        assign(workOf(pullRef), refusing);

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
        var two = OrganizationJobs.workspace(pullRef.workspaceId())
                .call(() -> reads.measure(
                        () -> sourceAccess.partlyWithheld(List.of(pullRef, other), SourceReadAudience.PROCESSING)));
        var three = OrganizationJobs.workspace(pullRef.workspaceId())
                .call(() -> reads.measure(() ->
                        sourceAccess.partlyWithheld(List.of(pullRef, other, third), SourceReadAudience.PROCESSING)));
        assertThat(two.value()).containsExactly(pullRef);
        assertThat(three.value()).containsExactly(pullRef);
        // A history read asks about all of its items at once. Both reads look up the refusing person and the author:
        // one pull request alone can stop at the refusing person.
        assertThat(three.cost().statements()).isEqualTo(two.cost().statements());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldPermitDeliveryOnAPullRequestWhoseCommenterChoseNoAi(IdentityProviderType type) {
        var fixture = fixture(type);
        long workspaceId = fixture.workspace().getId();
        var pullRef = recordedPullRequest(fixture);
        var refusing = memberWithNoAi(fixture);
        comment(pullRef, fixture.author(), "The author explains the change", "2026-10-01T11:00:00Z");
        comment(pullRef, refusing, "Words that no model may read", "2026-10-01T12:00:00Z");
        // A whole read of the discussion, so only the refusal leaves a part of it out.
        var change = workOf(pullRef);
        if (type == IdentityProviderType.GITHUB) change(jdbc, change, Map.of("discussion_read_whole", true));
        else change(jdbc, change, Map.of("discussions_read_whole", true, "discussions_unstored_notes", "NONE"));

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
    void shouldStopReturningADeletedComment(IdentityProviderType type) {
        var fixture = fixture(type);
        var pullRef = recordedPullRequest(fixture);
        long deleted = comment(pullRef, fixture.author(), "Words that were taken back", "2026-10-01T13:00:00Z");
        var entry = new DiscussionEntries.Entry(DiscussionEntries.Kind.ISSUE_COMMENT, deleted);
        long workId = StoredWorkFixtures.mirrorId(pullRef);
        assertThat(stored.present(pullRef.workspaceId(), workId, Set.of(entry))).containsExactly(entry);

        String table = type == IdentityProviderType.GITHUB ? "github.comment" : "gitlab.note";
        long row = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT c.id FROM " + table + " c WHERE c.server_id=? AND c.native_id=?",
                Long.class,
                fixture.repository().serverId(),
                deleted));
        assertThat(jdbc.update("DELETE FROM " + table + " WHERE id=?", row)).isOne();
        assertThat(stored.present(pullRef.workspaceId(), workId, Set.of(entry))).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldReadAPullRequestWhoseIdIsAlsoTheIdOfAReview(IdentityProviderType type) {
        var fixture = fixture(type);
        var pullRef = recordedPullRequest(fixture);
        var pinned = pin(pullRef, null).version();
        long id = StoredWorkFixtures.mirrorId(pullRef);
        for (var other : List.of(IdentityProviderType.GITHUB, IdentityProviderType.GITLAB)) {
            var reviewed = other == type ? fixture : fixture(other);
            long change = StoredWorkFixtures.mirrorId(recordedPullRequest(reviewed, 42));
            long reviewer = Objects.requireNonNull(reviewed.author().getId());
            if (other == IdentityProviderType.GITHUB)
                jdbc.update(
                        "INSERT INTO github.review(id,server_id,native_id,pull_request_id,author_id,state,"
                                + "is_dismissed) VALUES (?,?,?,?,?,'APPROVED',false)",
                        id,
                        reviewed.repository().serverId(),
                        id,
                        change,
                        reviewer);
            else
                jdbc.update(
                        "INSERT INTO gitlab.approval(id,merge_request_id,user_id) VALUES (?,?,?)",
                        id,
                        change,
                        reviewer);

            assertThat(pin(pullRef, null).version()).isEqualTo(pinned);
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
        long row = StoredWorkFixtures.mirrorId(pullRef);
        var stranger = fixture(type);
        long other = stranger.workspace().getId();
        var own = recordedPullRequest(stranger);
        var attempts = List.of(
                new ItemRef(other, pullRef.itemId(), pullRef.kind(), own.connectionId()),
                new ItemRef(other, own.itemId(), own.kind(), pullRef.connectionId()));
        assertThat(pin(pullRef, null).item()).isEqualTo(pullRef);
        assertThat(pin(own, null).item()).isEqualTo(own);
        clearInvocations(stored);

        attempts.forEach(this::assertRefused);
        assertThat(OrganizationJobs.workspace(other).call(() -> itemAccess.labels(other, List.of(pullRef.itemId()))))
                .isEmpty();
        assertRowNotRead(row);

        var connection = connections
                .findActive(fixture.workspace().getId(), Objects.requireNonNull(IntegrationKind.of(type)))
                .orElseThrow();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(connection);
        clearInvocations(stored);

        attempts.forEach(this::assertRefused);
        assertRowNotRead(row);
        assertThat(pin(own, null).item()).isEqualTo(own);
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
        OrganizationJobs.workspace(workspaceId).run(() -> checkRevocation(fixture, workspaceId));
    }

    private void checkRevocation(Fixture fixture, long workspaceId) {
        var type = fixture.provider().getType();
        var pullRef = recordedPullRequest(fixture);
        var issueRef = StoredWorkFixtures.selectWork(
                workspaceId,
                writer.parentId(pullRef).orElseThrow(),
                progressIssue(fixture, 75, null).id());
        var refs = List.of(pullRef, issueRef);
        var mergedAt = Instant.parse("2026-10-14T10:00:00Z");
        change(jdbc, workOf(pullRef), Map.of("merged_at", Timestamp.from(mergedAt)));
        var pinned = refs.stream().map(ref -> pin(ref, null)).toList();
        confirmPublic(workspaceId);
        assertThat(references.preview(workspaceId, 73L, refs)).containsOnlyKeys(pullRef.itemId(), issueRef.itemId());
        assertThat(sources.labels(workspaceId, refs)).containsOnlyKeys(pullRef.itemId(), issueRef.itemId());
        assertThat(mergeTimes.mergedAt(workspaceId, refs)).isEqualTo(Map.of(pullRef.itemId(), mergedAt));
        assertThat(refs).allSatisfy(ref -> assertThat(currentVersion(ref)).isPresent());
        var connection = connections
                .findActive(workspaceId, Objects.requireNonNull(IntegrationKind.of(type)))
                .orElseThrow();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connection = connections.saveAndFlush(connection);
        clearInvocations(stored);

        var wrongKind = new ItemRef(workspaceId, pullRef.itemId(), issueRef.kind(), pullRef.connectionId());
        assertNotVisible(() -> sources.labels(workspaceId, List.of(wrongKind)));
        assertThat(sources.labels(workspaceId, refs)).isEmpty();
        assertThat(sources.modelLabels(workspaceId, refs)).isEmpty();
        assertThat(mergeTimes.mergedAt(workspaceId, refs)).isEmpty();
        for (var snapshot : pinned) {
            var ref = snapshot.item();
            assertThat(sourceAccess.permits(ref, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                    .isFalse();
            assertUnavailable(ref, ItemCaptureCode.ITEM_NOT_VISIBLE);
            assertNotVisible(() -> currentVersion(ref));
            assertRowNotRead(StoredWorkFixtures.mirrorId(ref));
        }
        assertThat(references.preview(workspaceId, 73L, refs)).isEmpty();

        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        assertThat(sources.labels(workspaceId, refs)).containsOnlyKeys(pullRef.itemId(), issueRef.itemId());
        assertThat(pin(pullRef, null).item()).isEqualTo(pullRef);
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

    private long comment(ItemRef pullRef, ProviderUser author, String body, String createdAt) {
        return message(jdbc, workOf(pullRef), author.getId(), body, Instant.parse(createdAt));
    }

    /** A part of the work that its people keep from AI holds back the checks that rest on it, and no others. */
    @Test
    void shouldDeliverADescriptionOnlyResultButNotADiffResultWhenACommitAuthorChoseNoAi() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        commitOn(fixture, pullRef, memberWithNoAi(fixture));
        var check = checkOn(fixture, pullRef, fixture.author());
        retainCompleteCustody(check);

        assertThat(deliverable(check)).isFalse();

        citeOnly(check, PullRequestContentSource.CORE);
        assertThat(deliverable(check)).isTrue();
    }

    /** The commits that are stored now can differ from those that the review read. */
    @Test
    void shouldHoldBackADiffResultWhileAPersonWhoMadeTheChangeRefusesAlsoWithoutAStoredCommit() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        var maker = person(fixture, "maker");
        var account = link(fixture, maker, checkData.member(pullRef.workspaceId()));
        var check = checkOn(fixture, pullRef, fixture.author());
        retainCustody(check, copy(fixture, maker).withMadeChange(true));
        assertThat(deliverable(check)).isTrue();
        assertThat(standing(check)).isTrue();

        refuse(account);
        assertThat(deliverable(check)).isFalse();
        // A person reads what an earlier review recorded, and that is no new use of AI.
        assertThat(standing(check)).isTrue();
        jdbc.update("UPDATE account SET ai_choice='CLOUD',ai_choice_at=now() WHERE id=?", account.getId());
        assertThat(deliverable(check)).isTrue();

        jdbc.update("UPDATE account SET status='BLOCKED' WHERE id=?", account.getId());
        assertThat(deliverable(check)).isFalse();
        assertThat(standing(check)).isFalse();

        citeOnly(check, PullRequestContentSource.CORE);
        assertThat(deliverable(check)).isTrue();
        assertThat(standing(checks.findById(check.getId()).orElseThrow())).isTrue();
    }

    @Test
    void shouldDeliverADiffResultWhenAPersonWhoMadeNoneOfTheChangeRefusesOrIsBlocked() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        var commenter = person(fixture, "commenter");
        var account = link(fixture, commenter, checkData.member(pullRef.workspaceId()));
        var check = checkOn(fixture, pullRef, fixture.author());
        retainCustody(check, copy(fixture, commenter).withMadeChange(false));

        refuse(account);
        assertThat(deliverable(check)).isTrue();
        jdbc.update("UPDATE account SET ai_choice='CLOUD',status='BLOCKED' WHERE id=?", account.getId());
        assertThat(deliverable(check)).isTrue();
    }

    /** The mark is read when the check is read: an erasure can set it long after the review. */
    @Test
    void shouldHoldBackADiffResultWithoutKnownMakersWhenAnErasureTookAnAuthorOffTheChange() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        var author = person(fixture, "author");
        long commitId = commitOn(fixture, pullRef, author);
        var earlier = checkOn(fixture, pullRef, fixture.author());
        retainCustody(earlier, copy(fixture, author));
        var known = checkOn(fixture, pullRef, person(fixture, "developer"));
        retainCustody(known, copy(fixture, author).withMadeChange(true));

        // Neither a commit without a message nor an erased committer takes an author off the change.
        new GitActorRows(jdbc).erase(commitId, "COMMITTER");
        jdbc.update("UPDATE git.commit SET message=? WHERE id=?", "", commitId);
        assertThat(sourceAccess.partlyErased(List.of(pullRef))).isEmpty();
        assertThat(deliverable(earlier)).isTrue();

        jdbc.update("UPDATE git.commit SET text_erased=? WHERE id=?", true, commitId);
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
     * An erased person refused nothing before, so only the stored commits lead to the checks about a change that they
     * wrote with another developer.
     */
    @Test
    void shouldEraseAnEarlierResultOfAnotherDeveloperOnlyWhenItCouldReadAChangeThatThePersonWrote() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        var coAuthor = person(fixture, "co-author");
        var committer = person(fixture, "committer");
        var author = person(fixture, "author");
        var secondCoAuthor = person(fixture, "contributor");
        var shared = commit(fixture, "a", author, committer);
        contributors.upsertContributor(shared.getId(), coAuthor.getId(), "CO_AUTHOR", "C", "c@example.com", 1);
        contributors.upsertContributor(shared.getId(), committer.getId(), "COMMITTER", "D", "d@example.com", 0);
        contributors.upsertContributor(shared.getId(), secondCoAuthor.getId(), "CO_AUTHOR", "E", "e@example.com", 2);
        contains(pullRef, shared.getId());
        var earlier = checkOn(fixture, pullRef, fixture.author());
        retainCustody(earlier, copy(fixture, fixture.author()));
        var withoutRecord = checkOn(fixture, pullRef, person(fixture, "second"));
        var onSubmittedReview = checkOn(fixture, recordedReview(fixture, pullRef), person(fixture, "seventh"));
        var titleOnly = checkOn(fixture, pullRef, person(fixture, "third"));
        citeOnly(titleOnly, PullRequestContentSource.CORE);
        var known = checkOn(fixture, pullRef, person(fixture, "fourth"));
        retainCustody(known, copy(fixture, fixture.author()).withMadeChange(false));
        var unnamedSource = checkOn(fixture, pullRef, person(fixture, "eighth"));
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update("UPDATE review_check SET source_kinds=NULL WHERE id=?", unnamedSource.getId());
        });
        var ofOthers = checkOn(fixture, recordedPullRequest(fixture, 42), person(fixture, "sixth"));

        assertThat(List.of(coAuthor, author, secondCoAuthor))
                .allSatisfy(writer -> assertThat(unattributed.of(scopeOf(fixture, writer)))
                        .containsExactlyInAnyOrder(
                                earlier.getId(),
                                withoutRecord.getId(),
                                onSubmittedReview.getId(),
                                unnamedSource.getId()));
        assertThat(unattributed.of(scopeOf(fixture, committer))).isEmpty();

        erase(fixture, coAuthor);

        assertThat(List.of(earlier, withoutRecord, onSubmittedReview, unnamedSource))
                .allSatisfy(check -> assertThat(stored(check)).isFalse());
        assertThat(List.of(titleOnly, known, ofOthers))
                .allSatisfy(check -> assertThat(stored(check)).isTrue());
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
                        "SELECT text_erased FROM git.commit WHERE repository_id=? ORDER BY sha",
                        Boolean.class,
                        fixture.repository().id()))
                .containsExactly(true, false);
    }

    /** An earlier check about a change whose one commit links nobody as its author. */
    private ReviewCheck committedBy(
            Fixture fixture, ItemRef pullRef, String digit, ProviderUser committer, String authorEmail) {
        var commit = commit(fixture, digit, null, committer);
        contributors.upsertContributor(commit.getId(), null, "AUTHOR", "Writer", authorEmail, 0);
        contributors.upsertContributor(
                commit.getId(), committer.getId(), "COMMITTER", committer.getLogin(), "person@example.com", 0);
        contains(pullRef, commit.getId());
        return checkOn(fixture, pullRef, person(fixture, "developer-" + digit));
    }

    private boolean stored(ReviewCheck check) {
        return checks.findByIdAndWorkspaceId(check.getId(), check.getWorkspaceId())
                .isPresent();
    }

    private static PersonScope scopeOf(Fixture fixture, ProviderUser person) {
        return new PersonScope(null, List.of(identityOf(fixture, person)), List.of(person.getId()));
    }

    private static PersonIdentity identityOf(Fixture fixture, ProviderUser person) {
        return new PersonIdentity(
                Objects.requireNonNull(fixture.provider().getId()), Long.toString(person.getNativeId()), null);
    }

    private void erase(Fixture fixture, ProviderUser person) {
        var administrator = new Account("Administrator");
        administrator.setOrganizationAdmin(true);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var erasure = personData
                .preview(adminId, null, List.of(identityOf(fixture, person)))
                .request();
        personData.requestErasure(erasure.getId(), adminId, true, false);
        personData.run(erasure.getId());
        assertThat(personData.get(erasure.getId()).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private boolean standing(ReviewCheck check) {
        return !authorization
                .permitsHumanStanding(check.getWorkspaceId(), List.of(check.facts()))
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
        var check = checkData.check(declaring, CheckOutcome.MET, Instant.now().minusSeconds(30));
        retainCompleteCustody(check);
        citeOnly(check, PullRequestContentSource.CORE);

        assertThat(deliverable(check)).isFalse();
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
                base.commentAtPlace(),
                base.guidance());
    }

    @Test
    void shouldDeliverADescriptionOnlyResultWhoseCaptureNamedARefusingCommitAuthor() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        var refusing = memberWithNoAi(fixture);
        commitOn(fixture, pullRef, refusing);
        var check = checkOn(fixture, pullRef, fixture.author());
        citeOnly(check, PullRequestContentSource.CORE);
        retainCustody(check, copy(fixture, fixture.author()), copy(fixture, refusing));

        assertThat(deliverable(check)).isTrue();
    }

    @Test
    void shouldDeliverAResultAboutTheAuthorWhenOnlyACommenterChoseNoAi() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        var refusing = memberWithNoAi(fixture);
        var check = checkOn(fixture, pullRef, fixture.author());
        citeOnly(check, PullRequestContentSource.CORE);
        retainCustody(check, copy(fixture, fixture.author()), copy(fixture, refusing));

        assertThat(deliverable(check)).isTrue();
    }

    @Test
    void shouldDeliverAReviewCheckWhenThePullRequestAuthorChoseNoAi() {
        var fixture = fixture(IdentityProviderType.GITHUB);
        var pullRef = recordedPullRequest(fixture);
        var reviewer = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "reviewer-" + UUID.randomUUID(),
                fixture.provider()));
        long review = review(
                workOf(pullRef), reviewer, "Review words", "e".repeat(40), Instant.parse("2026-10-01T11:00:00Z"));
        var reviewRef = StoredWorkFixtures.selectReview(pullRef.workspaceId(), pullRef.itemId(), review);
        refuse(link(fixture, fixture.author(), checkData.member(pullRef.workspaceId())));
        var scenario = parentScenario(fixture, reviewRef);
        link(fixture, reviewer, scenario.account());
        var check = checkData.check(scenario, CheckOutcome.MET, Instant.now().minusSeconds(30));
        citeOnly(check, PullRequestContentSource.CORE);
        retainCustody(check, copy(fixture, reviewer), copy(fixture, fixture.author()));

        assertThat(deliverable(check)).isTrue();
        // A review is titled after its pull request, and that title is the refusing author's words.
        var title = Objects.requireNonNull(sources.labels(reviewRef.workspaceId(), List.of(reviewRef))
                        .get(reviewRef.itemId()))
                .title();
        assertThat(Objects.requireNonNull(sources.modelLabels(reviewRef.workspaceId(), List.of(reviewRef))
                                .get(reviewRef.itemId()))
                        .title())
                .isNotEqualTo(title);
    }

    private @Nullable NoLongerHolds lapsed(ReviewCheck check) {
        return resultsNow.lapsed(check.getWorkspaceId(), List.of(check)).get(check.getId());
    }

    private boolean deliverable(ReviewCheck check) {
        return authorization.permits(
                check.getWorkspaceId(), check.getId(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
    }

    /** A check about {@code developer}, whose provider identity is linked to the account that the check names. */
    private ReviewCheck checkOn(Fixture fixture, ItemRef item, ProviderUser developer) {
        var scenario = parentScenario(fixture, item);
        link(fixture, developer, scenario.account());
        return checkData.check(scenario, CheckOutcome.MET, Instant.now().minusSeconds(30));
    }

    /** Points the check's one quote at {@code kind}, as a review that never read the change records it. */
    private void citeOnly(ReviewCheck check, SourceKind kind) {
        // Only admission writes evidence.
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE evidence SET source=? WHERE workspace_id=? AND check_id=?",
                    kind.value(),
                    check.getWorkspaceId(),
                    check.getId());
            jdbc.update(
                    "UPDATE review_check SET source_kinds=ARRAY[CAST(? AS text)] WHERE workspace_id=? AND id=?",
                    kind.value(),
                    check.getWorkspaceId(),
                    check.getId());
        });
    }

    private long commitOn(Fixture fixture, ItemRef pullRef, ProviderUser author) {
        var commit = new Commit();
        commit.setSha("c".repeat(40));
        commit.setMessage("Part of the change");
        commit.setAuthoredAt(Instant.now());
        commit.setCommittedAt(Instant.now());
        commit.setRepositoryId(fixture.repository().id());
        Long commitId = commits.saveAndFlush(commit).getId();
        contributors.upsertContributor(commitId, author.getId(), "AUTHOR", author.getLogin(), "", 0);
        contains(pullRef, commitId);
        return commitId;
    }

    private static PersonCopyIdentity copy(Fixture fixture, ProviderUser person) {
        return new PersonCopyIdentity(
                fixture.provider().getType().name(),
                Objects.requireNonNull(fixture.provider().getId()),
                String.valueOf(person.getNativeId()),
                null);
    }

    private Account link(Fixture fixture, ProviderUser user, Account account) {
        var identity = new Identity();
        identity.setAccount(account);
        identity.setServerId(Objects.requireNonNull(fixture.provider().getId()));
        identity.setProviderUserKey(String.valueOf(user.getNativeId()));
        identityRows.saveAndFlush(identity);
        return account;
    }

    private void refuse(Account account) {
        jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", account.getId());
    }

    @Autowired
    private GitAccountQuestionRepository gitQuestions;

    @Autowired
    private CommitIdentityResolutionService gitAnswers;

    @Autowired
    private GitCommitAuthors gitAuthors;

    private static final String AUTHOR_EMAIL = "writer@example.test";

    private Commit commitWithoutAccount(Fixture fixture, ItemRef pull) {
        var commit = commit(fixture, "c", null, null);
        contributors.upsertContributor(commit.getId(), null, "AUTHOR", "Ada", AUTHOR_EMAIL, 0);
        contains(pull, commit.getId());
        return commit;
    }

    private long askForAuthor(Fixture fixture) {
        long repository = fixture.repository().id();
        gitQuestions.queueUnlinkedPeople(
                List.of(repository), true, Instant.now().plusSeconds(86400));
        return gitQuestions.findPendingEmails(repository, 1, true).getFirst().getId();
    }

    private void answerForAuthor(Fixture fixture, Answer answer) {
        gitAnswers.apply(
                askForAuthor(fixture),
                fixture.repository().id(),
                fixture.repository().serverId(),
                AUTHOR_EMAIL,
                answer);
    }

    private Map<String, GitCommitAuthors.Authors> readAuthors(Fixture fixture, Commit commit) {
        var key = new RepositoryKey(
                fixture.workspace().getId(), fixture.repository().id());
        var details = new CommitDetails(
                commit.getSha(),
                "Subject",
                null,
                "Name in clone",
                AUTHOR_EMAIL,
                Instant.EPOCH,
                "Committer",
                "",
                Instant.EPOCH,
                0,
                0,
                0,
                List.of(),
                List.of(),
                "Subject");
        return gitAuthors.authors(key, List.of(details));
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldWithholdAnUnlinkedAuthorsChangeWhenACoAuthorChoseNoAi(IdentityProviderType type) {
        var fixture = fixture(type);
        var pull = recordedPullRequest(fixture);
        var commit = commitWithoutAccount(fixture, pull);
        answerForAuthor(fixture, new Answer.NoAccount());
        var other = memberWithNoAi(fixture);
        contributors.upsertContributor(commit.getId(), other.getId(), "CO_AUTHOR", "Bea", "other@example.test", 1);

        assertThat(readAuthors(fixture, commit))
                .containsEntry(commit.getSha(), new GitCommitAuthors.Authors(null, Set.of(identityOf(fixture, other))));
        assertThat(sourceAccess.partlyWithheld(List.of(pull), SourceReadAudience.PROCESSING))
                .containsExactly(pull);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldLeaveACommitIncompleteWhenTheHostDoesNotAnswer(IdentityProviderType type) {
        var fixture = fixture(type);
        var commit = commitWithoutAccount(fixture, recordedPullRequest(fixture));
        assertThat(readAuthors(fixture, commit)).isEmpty();
        answerForAuthor(fixture, new Answer.NoAccount());
        assertThat(readAuthors(fixture, commit)).containsKey(commit.getSha());

        long question = askForAuthor(fixture);
        assertThat(readAuthors(fixture, commit)).isEmpty();
        gitAnswers.miss(question, 0, 1);
        assertThat(readAuthors(fixture, commit)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldApplyNoAiOnTheFirstReadAfterTheHostLinksAnAuthor(IdentityProviderType type) {
        var fixture = fixture(type);
        var pull = recordedPullRequest(fixture);
        var refusing = memberWithNoAi(fixture);
        var commit = commitWithoutAccount(fixture, pull);
        answerForAuthor(fixture, new Answer.NoAccount());
        assertThat(readAuthors(fixture, commit))
                .containsEntry(commit.getSha(), new GitCommitAuthors.Authors(null, Set.of()));
        assertThat(sourceAccess.partlyWithheld(List.of(pull), SourceReadAudience.PROCESSING))
                .isEmpty();

        answerForAuthor(fixture, new Answer.Account(refusing.getId(), refusing.getNativeId()));
        var writer = identityOf(fixture, refusing);
        assertThat(readAuthors(fixture, commit))
                .containsEntry(commit.getSha(), new GitCommitAuthors.Authors(writer, Set.of(writer)));
        assertThat(sourceAccess.partlyWithheld(List.of(pull), SourceReadAudience.PROCESSING))
                .containsExactly(pull);
    }

    private ProviderUser memberWithNoAi(Fixture fixture) {
        var user = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "refuser-" + UUID.randomUUID(),
                fixture.provider()));
        refuse(link(fixture, user, checkData.member(fixture.workspace().getId())));
        return user;
    }

    private ReviewIntegrationData.Scenario parentScenario(Fixture fixture, ItemRef item) {
        var definition = DefinitionTestFixtures.definition(
                item.kind(), "Track parent progress", "Check tracked progress.", null);
        // A submitted review has its own event, and only its reviewer can be the person a practice is about.
        if (item.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW))
            definition = DefinitionTestFixtures.withAbout(
                    DefinitionTestFixtures.withReviewOn(
                            definition,
                            new ReviewOn(List.of(ScmItemEvents.PULL_REQUEST_REVIEW_SUBMITTED.common()), Map.of())),
                    AboutRole.REVIEWER);
        return scenario(fixture, item, definition);
    }

    private ReviewIntegrationData.Scenario scenario(Fixture fixture, ItemRef item, PracticeDefinition definition) {
        var account = checkData.member(item.workspaceId());
        var practice = practiceVersions.create(new PracticeVersionService.NewPractice(
                fixture.workspace().getId(),
                "progress-" + UUID.randomUUID(),
                PracticeKind.of(item.kind()),
                definition,
                null,
                0,
                account.getId()));
        var scenario = new ReviewIntegrationData.Scenario(
                fixture.workspace(),
                account,
                practice,
                WorkFixtures.item(itemRows, item).orElseThrow());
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
        var item = StoredWorkFixtures.selectWork(fixture.workspace().getId(), holder.itemId(), parent.id());
        var canonical = pin(item, null).version();
        var scenario = parentScenario(fixture, item);
        var at = Instant.now();
        var current = checkData.check(scenario, CheckOutcome.MET, at, at, canonical.value());
        connectAs(fixture, fixture.repository().nativeId() == 13L ? 14L : 13L);
        assertUnavailable(item, ItemCaptureCode.ITEM_NOT_VISIBLE);

        assertThat(lapsed(current)).isNull();
        assertThat(WorkFixtures.item(itemRows, item).orElseThrow().getRemovedAt())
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
        var item = StoredWorkFixtures.selectWork(workspaceId, holder.itemId(), issue.id());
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
        var item = StoredWorkFixtures.selectWork(workspaceId, holder.itemId(), issue.id());
        var canonical = pin(item, null).version();
        var scenario = parentScenario(fixture, item);
        var at = Instant.now();
        var check = checkData.check(scenario, CheckOutcome.MET, at, at, canonical.value());
        var pending = feedbackRows.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .reviewId(check.getReviewId())
                .itemKind(item.kind().value())
                .itemId(item.itemId())
                .developerId(Objects.requireNonNull(scenario.account().getId()))
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.READY)
                .body("Track the remaining child work.")
                .createdAt(at)
                .build());
        confirmPublic(workspaceId);
        var ordered = OrganizationJobs.workspace(workspaceId).call(() -> targets.resolve(pending));
        assertThat(ordered.reachable().subject()).isEqualTo(fixture.repository().path() + "#" + issue.number());

        OrganizationJobs.workspace(workspaceId)
                .run(() -> monitorService.removeRepositoryFromMonitor(
                        fixture.workspace().getWorkspaceSlug(),
                        WorkspaceTestFixtures.sourceId(workspaceId),
                        fixture.repository().path()));

        assertThat(monitored.repositories(workspaceId)).doesNotContainKey(holder.itemId());
        assertThatThrownBy(() -> pin(item, null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refused -> assertThat(refused.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
        assertThatThrownBy(() -> OrganizationJobs.workspace(workspaceId).call(() -> targets.resolve(pending)))
                .isInstanceOfSatisfying(
                        FeedbackTargetResolver.TargetUnavailable.class,
                        refused -> assertThat(refused.reason()).isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE));
        var stoppedAfterTheOrder = OrganizationJobs.workspace(workspaceId).call(() -> targets.current(ordered));
        assertThatThrownBy(stoppedAfterTheOrder::reachable).isInstanceOf(FeedbackNotSentException.class);
        assertThat(WorkFixtures.item(itemRows, workspaceId, holder.itemId()))
                .hasValueSatisfying(kept -> assertThat(kept.getRemovedAt()).isNull());

        var stopped = OrganizationJobs.workspace(workspaceId)
                .call(() ->
                        stoppedProjects.getStoppedProjects(workspaceId, WorkspaceTestFixtures.sourceId(workspaceId)));
        assertThat(stopped)
                .singleElement()
                .satisfies(project -> assertThat(project.itemId()).isEqualTo(holder.itemId()));
        OrganizationJobs.workspace(workspaceId)
                .run(() -> stoppedProjects.removeStoppedProject(
                        workspaceId,
                        WorkspaceTestFixtures.sourceId(workspaceId),
                        fixture.repository().nativeId(),
                        stopped.getFirst().receipt()));

        assertThat(WorkFixtures.item(itemRows, workspaceId, holder.itemId()))
                .hasValueSatisfying(
                        removed -> assertThat(removed.getRemovedAt()).isNotNull());
        assertThat(stored.repository(fixture.repository().id())).isEmpty();
        assertThat(checks.findById(check.getId())).isPresent();
        assertThat(feedbackRows.findById(pending.getId()))
                .hasValueSatisfying(kept -> assertThat(kept.getState()).isEqualTo(FeedbackState.READY));
        assertThat(WorkFixtures.item(itemRows, workspaceId, item.itemId())).isPresent();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldLapseAResultOnceTheEvidenceHasAnotherLabel(IdentityProviderType type) {
        var setup = progressFixture(type, 110);
        var item = setup.item();
        var before = pin(item, null).version();
        var at = Instant.now().minusSeconds(10);
        var current = checkData.check(setup.scenario(), CheckOutcome.MET, at, at, before.value());
        var place = setup.fixture().repository();
        String tool = place.gitHub() ? "github" : "gitlab";
        long label = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO " + tool + ".label (server_id, native_id, "
                        + (place.gitHub() ? "repository_id" : "project_id")
                        + ", name, color) VALUES (?, ?, ?, 'triaged', 'abcdef') RETURNING id",
                Long.class,
                place.serverId(),
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                place.id()));
        jdbc.update(
                "INSERT INTO " + tool + ".issue_label (issue_id, label_id) VALUES (?, ?)",
                StoredWorkFixtures.mirrorId(item),
                label);
        assertThat(pin(item, null).version()).isNotEqualTo(before);
        assertThat(lapsed(current)).isEqualTo(NoLongerHolds.WORK_CHANGED);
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
            StoredWorkFixtures.closes(workspace.getId(), StoredWorkFixtures.mirrorId(pull), issue.id());
        }
        var updated = payloads().issue(issue.id());
        publish(new ScmDomainEvent.IssueUpdated(updated, Set.of("title"), progressContext(issueOwner, type)));

        Supplier<List<Long>> notified = () -> jdbc.queryForList(
                """
                        SELECT e.workspace_id FROM item_event e
                        JOIN item i ON i.workspace_id=e.workspace_id AND i.id=e.item_id
                        JOIN item selected ON selected.kind=i.kind AND selected.native_id=i.native_id AND selected.server_id=i.server_id
                        WHERE selected.workspace_id=? AND selected.id=? AND e.name=?
                        """,
                Long.class,
                pull.workspaceId(),
                pull.itemId(),
                (type == IdentityProviderType.GITHUB
                                ? ScmItemEvents.PULL_REQUEST_LINKED_ISSUE_UPDATED
                                : ScmItemEvents.MERGE_REQUEST_LINKED_ISSUE_UPDATED)
                        .value());
        assertThat(notified.get()).isEmpty();
        publish(new ScmDomainEvent.IssueUpdated(
                updated, Set.of("title"), EventContext.forSync(first.getId(), null, type, Instant.now())));
        assertThat(notified.get()).containsExactly(first.getId());
        publish(new ScmDomainEvent.IssueUpdated(
                updated, Set.of("title"), EventContext.forSync(second.getId(), null, type, Instant.now())));
        assertThat(notified.get()).containsExactlyInAnyOrder(first.getId(), second.getId());
        assertThat(jdbc.queryForObject(
                        """
                SELECT count(*) FROM item i JOIN item selected ON selected.kind=i.kind
                 AND selected.native_id=i.native_id AND selected.server_id=i.server_id
                WHERE i.workspace_id=? AND selected.workspace_id=? AND selected.id=?
                """, Long.class, issueOwner.workspace().getId(), pull.workspaceId(), pull.itemId()))
                .isZero();
    }

    @ParameterizedTest
    @CsvSource({"GITHUB, false", "GITHUB, true", "GITLAB, false", "GITLAB, true"})
    void shouldNoLongerHoldTheParentResultAndReviewOnlyRecentProgressWhenASyncFindsAClosedChild(
            IdentityProviderType type, boolean old) {
        var setup = progressFixture(type, 110);
        var item = setup.item();
        var at = Instant.now();
        var version = pin(item, null).version();
        var current = checkData.check(setup.scenario(), CheckOutcome.MET, at, at, version.value());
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
                                (type == IdentityProviderType.GITHUB
                                                ? ScmItemEvents.ISSUE_UPDATED
                                                : ScmItemEvents.WORK_ITEM_UPDATED)
                                        .value()))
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
        StoredWorkFixtures.closes(pull.workspaceId(), StoredWorkFixtures.mirrorId(pull), issue.id());
        publish(new ScmDomainEvent.IssueUpdated(
                payloads().issue(issue.id()), Set.of("title"), foundBySync(fixture, type)));

        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT state = 'EXPIRED' FROM review_occasion WHERE workspace_id=? AND item_id=? AND"
                                        + " name=?",
                                Boolean.class,
                                pull.workspaceId(),
                                pull.itemId(),
                                (type == IdentityProviderType.GITHUB
                                                ? ScmItemEvents.PULL_REQUEST_LINKED_ISSUE_UPDATED
                                                : ScmItemEvents.MERGE_REQUEST_LINKED_ISSUE_UPDATED)
                                        .value()))
                .isEqualTo(old);
    }

    /** The parent's own update says the opposite each time, so it cannot give the answer. */
    @ParameterizedTest
    @CsvSource({"GITHUB, 1, true", "GITLAB, 1, true", "GITHUB, 7, false", "GITLAB, 7, false"})
    void shouldMeasureSubIssueProgressOnlyByTheTimeOfItsReaderWhenASyncReportsIt(
            IdentityProviderType type, int parentUpdatedHoursAgo, boolean expired) {
        var setup = progressFixture(type, 130);
        onWorkspace(setup.item().workspaceId(), () -> {
            updated(setup.parent(), Instant.now().minus(Duration.ofHours(parentUpdatedHoursAgo)));
            publisher.publishEvent(new ScmDomainEvent.IssueUpdated(
                    payloads().issue(setup.parent().id()),
                    Set.of(ScmItemEvents.ISSUE_PROGRESS_FIELD),
                    Instant.now().minus(Duration.ofHours(expired ? 7 : 0)),
                    foundBySync(setup.fixture(), type),
                    null));
        });

        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT state = 'EXPIRED' FROM review_occasion WHERE workspace_id=? AND item_id=? AND"
                                        + " name=?",
                                Boolean.class,
                                setup.item().workspaceId(),
                                setup.item().itemId(),
                                (type == IdentityProviderType.GITHUB
                                                ? ScmItemEvents.ISSUE_UPDATED
                                                : ScmItemEvents.WORK_ITEM_UPDATED)
                                        .value()))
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
        var item = StoredWorkFixtures.selectWork(fixture.workspace().getId(), holder.itemId(), parent.id());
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

    private void publish(ScmDomainEvent.ContextualEvent event) {
        onWorkspace(Objects.requireNonNull(event.context().scopeId()), () -> publisher.publishEvent(event));
    }

    private void onWorkspace(long workspace, Runnable write) {
        OrganizationJobs.workspace(workspace).run(() -> transactions.executeWithoutResult(ignored -> write.run()));
    }

    private void changeChildState(Work child, boolean closed, EventContext context, IdentityProviderType type) {
        onWorkspace(Objects.requireNonNull(context.scopeId()), () -> {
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
        if (parent != null) StoredWorkFixtures.parent(fixture.workspace().getId(), issue.id(), parent.id());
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

    private void assign(Work change, ProviderUser person) {
        jdbc.update("INSERT INTO " + change.table() + "_assignee VALUES (?,?)", change.id(), person.getId());
    }

    private void contains(ItemRef change, Long commitId) {
        boolean gitHub = change.kind().equals(ScmItemEvents.PULL_REQUEST);
        jdbc.update(
                "INSERT INTO " + StoredWorkFixtures.workTable(gitHub, true) + "_commit ("
                        + (gitHub ? "pull_request_id" : "merge_request_id")
                        + ", commit_id) VALUES (?,?)",
                StoredWorkFixtures.mirrorId(change),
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
        var item = StoredWorkFixtures.selectWork(workspaceId, holder.itemId(), pullId);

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
            assertThat(repositoryReference.kind()).isEqualTo(holder.kind().value());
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
            WorkFixtures.withdraw(workspaceId, Objects.requireNonNull(item.connectionId()), item.itemId());
            var removed = Objects.requireNonNull(
                    productReferences.items(workspaceId, List.of(item.itemId())).get(item.itemId()));
            assertThat(removed.reference()).isEqualTo(ProviderReference.UNAVAILABLE);
            assertThat(removed.removedAt()).isNotNull();
            assertThat(productItems.find(workspaceId, item.itemId())).isEmpty();

            long unavailableId = WorkFixtures.supply(
                            workspaceId,
                            Objects.requireNonNull(holder.connectionId()),
                            item.kind(),
                            Long.toString(Long.MAX_VALUE),
                            holder.itemId())
                    .itemId();
            var unavailable = Objects.requireNonNull(
                    productReferences.items(workspaceId, List.of(unavailableId)).get(unavailableId));
            assertThat(unavailable.reference()).isEqualTo(ProviderReference.UNAVAILABLE);
        } finally {
            SecurityContextHolder.clearContext();
        }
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

        OrganizationJobs.workspace(pullRef.workspaceId())
                .run(() -> snapshot.executeWithoutResult(status -> {
                    var current = pin(pullRef, null);
                    assertThat(pin(pullRef, current.version()).version()).isEqualTo(current.version());
                    var other =
                            new ItemVersion("0".repeat(64), current.version().baseVersion());
                    assertThatThrownBy(() -> pin(pullRef, other))
                            .isInstanceOfSatisfying(
                                    ItemCaptureException.class,
                                    failure ->
                                            assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
                }));
    }

    /**
     * The database takes an erased author off the stored work (#6208), so no contributor is left to refuse it. The mark
     * on the work must refuse it instead, for each read and for a capture. Work of another person stays readable.
     */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldReadNoWorkThatArrivesAfterItsAuthorsErasure(IdentityProviderType type) {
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
        var issue = StoredWorkFixtures.selectWork(
                workspaceId,
                writer.parentId(pull).orElseThrow(),
                progressIssue(fixture, 42, null).id());
        var byColleague = new Fixture(
                fixture.workspace(), fixture.provider(), fixture.repository(), fixture.monitorId(), colleague);
        var colleaguesPull = recordedPullRequest(byColleague, 44);
        var erased = new LinkedHashMap<ItemRef, SourceKind>();
        erased.put(issue, IssueContentSource.CORE);
        erased.put(pull, PullRequestContentSource.CORE);
        if (type == IdentityProviderType.GITHUB) {
            erased.put(recordedReview(byColleague, pull), PullRequestContentSource.CORE);
            erased.put(recordedReview(fixture, colleaguesPull), PullRequestContentSource.CORE);
        } else {
            var change = workOf(colleaguesPull);
            long note = lineNote(change, fixture.author());
            assertThat(jdbc.queryForObject(
                            "SELECT n.author_id IS NULL AND n.authored_text_erased FROM gitlab.note n"
                                    + " WHERE n.server_id=? AND n.native_id=?",
                            Boolean.class,
                            change.place().serverId(),
                            note))
                    .isTrue();
        }
        var readable = Map.of(
                StoredWorkFixtures.selectWork(
                        workspaceId,
                        writer.parentId(pull).orElseThrow(),
                        progressIssue(byColleague, 43, null).id()),
                IssueContentSource.CORE,
                colleaguesPull,
                PullRequestContentSource.CORE);

        boolean gitHub = type == IdentityProviderType.GITHUB;
        assertThat(jdbc.queryForList(
                        "SELECT w.author_id IS NULL AND w.authored_text_erased FROM "
                                + StoredWorkFixtures.workTable(gitHub, true)
                                + " w WHERE w.id=?"
                                + " UNION ALL SELECT w.author_id IS NULL AND w.authored_text_erased FROM "
                                + StoredWorkFixtures.workTable(gitHub, false) + " w WHERE w.id=?",
                        Boolean.class,
                        StoredWorkFixtures.mirrorId(pull),
                        StoredWorkFixtures.mirrorId(issue)))
                .containsExactly(true, true);
        var refs = Stream.concat(erased.keySet().stream(), readable.keySet().stream())
                .toList();
        var purpose = SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;
        SoftAssertions.assertSoftly(softly -> {
            for (var audience : SourceReadAudience.values()) {
                var batch = Objects.requireNonNull(OrganizationJobs.workspace(workspaceId)
                        .call(() -> transactions.execute(
                                status -> sourceAccess.prepareChecks(refs, purpose, audience).entrySet().stream()
                                        .collect(Collectors.toMap(
                                                Map.Entry::getKey,
                                                entry -> entry.getValue().getAsBoolean())))));
                for (var ref : refs) {
                    softly.assertThat(sourceAccess.permits(ref, purpose, audience))
                            .as("single read of %s for %s", ref.kind(), audience)
                            .isEqualTo(readable.containsKey(ref));
                    softly.assertThat(batch)
                            .as("batch read of %s for %s", ref.kind(), audience)
                            .containsEntry(ref, readable.containsKey(ref));
                }
            }
        });
    }

    private ItemRef recordedReview(Fixture reviewer, ItemRef pull) {
        long review = review(
                workOf(pull),
                reviewer.author(),
                "A remark on the change",
                "e".repeat(40),
                Instant.parse("2026-10-02T10:00:00Z"));
        return StoredWorkFixtures.selectReview(pull.workspaceId(), pull.itemId(), review);
    }

    private long review(Work change, ProviderUser reviewer, String body, String commit, Instant at) {
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var time = Timestamp.from(at);
        return Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO github.review (server_id, native_id, pull_request_id, author_id, state, is_dismissed,
                    body, commit_id, html_url, submitted_at)
                VALUES (?, ?, ?, ?, 'COMMENTED', false, ?, ?, ?, ?) RETURNING id
                """,
                Long.class,
                change.place().serverId(),
                nativeId,
                change.id(),
                reviewer.getId(),
                body,
                commit,
                change.url() + "#review",
                time));
    }

    private long lineNote(Work change, ProviderUser reviewer) {
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var time = Timestamp.from(Instant.now());
        long discussion = Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO gitlab.discussion (server_id, native_id, merge_request_id, resolved, created_at)
                VALUES (?, ?, ?, false, ?) RETURNING id
                """, Long.class, change.place().serverId(), "discussion-" + nativeId, change.id(), time));
        jdbc.update(
                """
                INSERT INTO gitlab.note (server_id, native_id, merge_request_id, discussion_id, author_id, body, web_url,
                    commit_sha, new_path, new_line, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'src/Main.java', 3, ?)
                """,
                change.place().serverId(),
                nativeId,
                change.id(),
                discussion,
                reviewer.getId(),
                "A remark on the change",
                change.url() + "#note_" + nativeId,
                "e".repeat(40),
                time);
        return nativeId;
    }

    /** The change behind an item, as a fixture names it. */
    private Work workOf(ItemRef pull) {
        long id = StoredWorkFixtures.mirrorId(pull);
        var work = stored.change(id).orElseThrow().work();
        var place = work.repository();
        return new Work(
                new Place(
                        "GITHUB".equals(pull.sourceTool()),
                        place.id(),
                        place.serverId(),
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
        contributors.upsertContributor(
                commit.getId(), author.getId(), "AUTHOR", author.getLogin(), "Author-" + address, 0);
        contributors.upsertContributor(
                commit.getId(), committer.getId(), "COMMITTER", committer.getLogin(), "Committer-" + address, 0);
        commits.saveAndFlush(commit);
        contributors.upsertContributor(commit.getId(), coAuthor.getId(), "CO_AUTHOR", "C", "Co-" + address, 1);
        contributors.upsertContributor(commit.getId(), null, "CO_AUTHOR", "D", "unlinked-" + address, 2);
        var fork = fixture(IdentityProviderType.GITHUB);
        var other = person(fork, "other");
        var elsewhere = commit(fork, "7", other, null);
        contributors.upsertContributor(
                elsewhere.getId(), other.getId(), "AUTHOR", other.getLogin(), "author-" + address, 0);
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
        var pull = recordedPullRequest(fixture, 41);
        long pullId = StoredWorkFixtures.mirrorId(pull);
        recordedPullRequest(fixture, 42);
        var updated = Instant.parse("2026-10-01T10:00:00Z");
        var later = updated.plusSeconds(1);
        jdbc.update("UPDATE gitlab.merge_request SET commits = ? WHERE id = ?", 1, pullId);
        // A commit that no row links yet: nobody asked for its author.
        assertThat(mergeRequestCommits.findIidsWithUnlinkedAuthors(repositoryId, later, later))
                .containsExactly("41");

        var head = commit(fixture, "c", person(fixture, "author"), null);
        contains(pull, head.getId());
        assertThat(mergeRequestCommits.findIidsWithUnlinkedAuthors(repositoryId, updated, later))
                .isEmpty();

        // After a force push the link to the replaced commit stays, and the new head has none.
        var pushed = commit(fixture, "a", person(fixture, "second"), null);
        new GitActorRows(jdbc).unlink(pushed.getId(), "AUTHOR");
        jdbc.update("UPDATE gitlab.merge_request SET head_sha = ? WHERE id = ?", pushed.getSha(), pullId);
        assertThat(mergeRequestCommits.findIidsWithUnlinkedAuthors(repositoryId, updated, later))
                .containsExactly("41");
        jdbc.update("UPDATE gitlab.merge_request SET head_sha = ? WHERE id = ?", head.getSha(), pullId);

        new GitActorRows(jdbc).unlink(head.getId(), "AUTHOR");
        assertThat(mergeRequestCommits.findIidsWithUnlinkedAuthors(repositoryId, updated, updated))
                .isEmpty();
        assertThat(mergeRequestCommits.findIidsWithUnlinkedAuthors(repositoryId, later, later))
                .containsExactly("41");
        jdbc.update("UPDATE gitlab.merge_request SET state = ? WHERE id = ?", "closed", pullId);
        assertThat(mergeRequestCommits.findIidsWithUnlinkedAuthors(repositoryId, updated, later))
                .containsExactly("41");
        assertThat(mergeRequestCommits.findIidsWithUnlinkedAuthors(repositoryId, later, later))
                .isEmpty();
        jdbc.update(
                "UPDATE gitlab.merge_request SET state = ?, deleted_at = ? WHERE id = ?",
                "opened",
                Timestamp.from(Instant.now()),
                pullId);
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
        contributors.upsertContributor(
                commit.getId(), author.getId(), "AUTHOR", author.getLogin(), "Owned-" + address, 0);
        contributors.upsertContributor(
                commit.getId(), committer.getId(), "COMMITTER", committer.getLogin(), "Owned-" + address, 0);
        commits.saveAndFlush(commit);
        contributors.upsertContributor(commit.getId(), coAuthor.getId(), "CO_AUTHOR", "C", "Owned-" + address, 1);
        profile.setEmail("Owned-" + address);
        users.saveAndFlush(profile);
        var elsewhere = fixture(IdentityProviderType.GITLAB);
        var stranger = person(elsewhere, "stranger");
        stranger.setEmail("owned-" + address);
        users.saveAndFlush(stranger);
        var foreign = commit(elsewhere, "7", stranger, null);
        contributors.upsertContributor(
                foreign.getId(), stranger.getId(), "AUTHOR", stranger.getLogin(), "owned-" + address, 0);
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
        var pullRef = recordedPullRequest(fixture);
        long pull = StoredWorkFixtures.mirrorId(pullRef);
        var author = person(fixture, "author");
        var committer = person(fixture, "committer");
        var coAuthor = person(fixture, "co-author");
        var rebased = commit(fixture, "a", author, committer);
        contributors.upsertContributor(rebased.getId(), committer.getId(), "COMMITTER", "B", "b@example.com", 0);
        contributors.upsertContributor(rebased.getId(), coAuthor.getId(), "CO_AUTHOR", "C", "c@example.com", 2);
        var both = person(fixture, "both");
        var own = commit(fixture, "b", both, both);
        for (var commit : List.of(rebased, own)) contains(pullRef, commit.getId());

        onWorkspace(pullRef.workspaceId(), () -> {
            assertThat(workPeople.usersOf(pull, Part.COMMIT_AUTHOR, Part.COMMITTER))
                    .containsExactlyInAnyOrder(author.getId(), committer.getId(), coAuthor.getId(), both.getId());
            assertThat(workPeople.usersOf(pull, Part.COMMIT_AUTHOR))
                    .containsExactlyInAnyOrder(author.getId(), coAuthor.getId(), both.getId());
        });
    }

    private ProviderUser person(Fixture fixture, String login) {
        return users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                login + "-" + UUID.randomUUID(),
                fixture.provider()));
    }

    private Commit commit(
            Fixture fixture, String digit, @Nullable ProviderUser author, @Nullable ProviderUser committer) {
        var commit = new Commit();
        commit.setSha(digit.repeat(40));
        commit.setMessage("Work on the repository");
        commit.setAuthoredAt(Instant.now());
        commit.setCommittedAt(Instant.now());
        commit.setRepositoryId(fixture.repository().id());
        commits.saveAndFlush(commit);
        if (author != null)
            contributors.upsertContributor(commit.getId(), author.getId(), "AUTHOR", author.getLogin(), "", 0);
        if (committer != null)
            contributors.upsertContributor(commit.getId(), committer.getId(), "COMMITTER", committer.getLogin(), "", 0);
        return commit;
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
        return StoredWorkFixtures.selectWork(holder.workspaceId(), holder.itemId(), pull.id());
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
            Workspace workspace, IdentityProvider provider, Place repository, long monitorId, ProviderUser author) {}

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

    private ItemSnapshot pin(ItemRef item, @Nullable ItemVersion requested) {
        return OrganizationJobs.workspace(item.workspaceId()).call(() -> sources.pin(item, requested));
    }

    private Optional<ItemVersion> currentVersion(ItemRef item) {
        return OrganizationJobs.workspace(item.workspaceId()).call(() -> sources.currentVersion(item));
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
        assertThatThrownBy(() -> pin(item, null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(code));
    }
}
