package de.tum.cit.aet.hephaestus.context.entities.actors.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemEventPersonDataCatalog;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.ScmPersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolPersonRows;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.WorkActors;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.StillMatchingErasure;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * An erased person is linked to no issue or pull request again (#6188): no assignee, requested reviewer, merger, review
 * thread resolver, item event actor or person of an item. The writers check first, the database triggers refuse a link that a row is
 * inserted or updated with, and the restricted-identity sweep removes a link that raced the erasure.
 */
class ErasedPersonLinksIntegrationTest extends BaseIntegrationTest {
    private static final long ORGANIZATION_ID = 961880001L;
    private static final long REPOSITORY_ID = 961880002L;
    private static final long ERASED_ID = 961880003L;
    private static final long OTHER_ID = 961880004L;
    private static final long ISSUE_OFFSET = 5_000_000_000L;
    private static final Instant CREATED = Instant.parse("2026-11-01T10:00:00Z");
    private static final Instant BEFORE_ERASURE = Instant.parse("2026-11-02T10:00:00Z");
    private static final Instant AFTER_ERASURE = Instant.parse("2026-11-03T10:00:00Z");

    /** The erasure's stores of the person's mirror row and their links to issues and pull requests. */
    private static final Set<String> LINK_STORES = Set.of(
            "provider_user",
            "github.issue_assignee",
            "github.pull_request_assignee",
            "github.requested_reviewer",
            "github.pull_request_merger",
            "github.issue_closer",
            "github.pull_request_closer",
            "github.reviewer_requester",
            "github.team_requester");

    @Autowired
    private GitHubIssueProcessor issues;

    @Autowired
    private GitHubPullRequestProcessor pullRequests;

    @Autowired
    private ScmPersonDataCatalog catalog;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ScmRestrictedIdentitySweep sweep;

    @Autowired
    private List<ToolPersonRows> tools;

    @Autowired
    private ErasureRequestRows requestRows;

    @Autowired
    private PersonDataRows personRows;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private ActorPlaces places;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private PullRequestRepository pullRequestRows;

    @Autowired
    private WorkActors workActors;

    @Autowired
    private PullRequestReviewThreadRepository threads;

    private IdentityProvider gitHub;
    private Repository repository;
    private Workspace workspace;

    @Autowired
    private ScmPersonSourceIdentityContributor people;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        gitHub = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var organization = new Organization();
        organization.setNativeId(ORGANIZATION_ID);
        organization.setLogin("erasure-org");
        organization.setName("Erasure org");
        organization.setAvatarUrl("https://avatars.githubusercontent.com/u/" + ORGANIZATION_ID);
        organization.setCreatedAt(CREATED);
        organization.setUpdatedAt(CREATED);
        organization.setHtmlUrl("https://github.com/erasure-org");
        organization.setServerId(Objects.requireNonNull(gitHub.getId()));
        organization = organizations.save(organization);

        repository = new Repository();
        repository.setNativeId(REPOSITORY_ID);
        repository.setName("repo");
        repository.setNameWithOwner("erasure-org/repo");
        repository.setHtmlUrl("https://github.com/erasure-org/repo");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(CREATED);
        repository.setUpdatedAt(CREATED);
        repository.setOrganization(organization);
        repository.setServerId(Objects.requireNonNull(gitHub.getId()));
        repository = repositories.save(repository);

        workspace = new Workspace();
        workspace.setWorkspaceSlug("erasure-refresh");
        workspace.setDisplayName("Erasure refresh");
        workspace.resume();
        workspace.setAccountLogin("erasure-org");
        workspace.setAccountType(AccountType.ORG);
        workspace = workspaces.save(workspace);
        long organizationId = organization.getId();
        OrganizationJobs.workspace(workspace.getId()).run(() -> {
            WorkFixtures.active(workspace.getId(), new ItemKind(ItemKind.GITHUB_REPOSITORY));
            WorkspaceTestFixtures.linkOrganization(workspace, organizationId);
        });
    }

    @Test
    void shouldAssignNoIssueToTheErasedPersonAgainOnARefresh() {
        issues.process(issue(BEFORE_ERASURE), context());
        long issueId = itemId(11);
        long erasedUser = userId(ERASED_ID);
        assertThat(assignees(issueId)).as("the seed assigns the person").contains(erasedUser);
        erase(erasedUser);
        assertThat(assignees(issueId)).doesNotContain(erasedUser);

        issues.process(issue(AFTER_ERASURE), context());

        assertThat(assignees(issueId))
                .as("the refresh assigns the other person only")
                .doesNotContain(erasedUser)
                .contains(userId(OTHER_ID));
    }

    @Test
    void shouldLinkNoPullRequestToTheErasedPersonAgainOnARefresh() {
        pullRequests.process(pullRequest(BEFORE_ERASURE), context());
        long pullRequestId = itemId(12);
        long erasedUser = userId(ERASED_ID);
        assertThat(reviewers(pullRequestId))
                .as("the seed asks the person for a review")
                .contains(erasedUser);
        assertThat(item(pullRequestId))
                .as("the seed names the person as merger")
                .containsEntry("merged_by_id", erasedUser);
        erase(erasedUser);

        transactions.executeWithoutResult(status -> {
            pullRequests.process(pullRequest(AFTER_ERASURE), context());
            // Read before the commit, which wakes the restricted-identity sweep, so the sweep did not clear a
            // merger. The DO UPDATE names the bound merger, and the merger trigger clears it there.
            assertThat(item(pullRequestId)).as("the refresh names no merger").containsEntry("merged_by_id", null);
        });

        assertThat(reviewers(pullRequestId))
                .as("the refresh asks the other person only for a review")
                .doesNotContain(erasedUser)
                .contains(userId(OTHER_ID));
        assertThat(assignees(pullRequestId))
                .as("the refresh assigns the other person only")
                .doesNotContain(erasedUser)
                .contains(userId(OTHER_ID));
    }

    /**
     * An earlier release left the erased person as the stored merger. The next refresh's DO UPDATE names the merger
     * column, so the merger trigger clears it there too.
     */
    @Test
    void shouldClearAnErasedMergerThatAnEarlierReleaseStoredOnTheNextRefresh() {
        pullRequests.process(pullRequest(BEFORE_ERASURE), context());
        long pullRequestId = itemId(12);
        long erasedUser = userId(ERASED_ID);
        assertThat(item(pullRequestId))
                .as("the seed names the person as merger")
                .containsEntry("merged_by_id", erasedUser);

        transactions.executeWithoutResult(status -> {
            // The restriction alone, without the erasure's stores, so the merger stays as an earlier release left it.
            // It commits with the refresh, so no sweep pass sees it first.
            restrict(ERASED_ID);
            pullRequests.process(pullRequest(AFTER_ERASURE), context());
            assertThat(item(pullRequestId))
                    .as("the refresh clears the stored erased merger")
                    .containsEntry("merged_by_id", null);
        });
    }

    /**
     * A session that read P as merger and resolver before the erasure cleared them saves other columns afterwards: the
     * UPDATE names only those columns, so it writes neither link back.
     */
    @Test
    void shouldKeepAClearedMergerAndResolverWhenASessionThatReadThemSavesTheRow() throws Exception {
        pullRequests.process(pullRequest(BEFORE_ERASURE), context());
        long pullRequestId = itemId(12);
        long erasedUser = userId(ERASED_ID);
        long threadId = 961_880_100L;
        new SchemaRowSeeder(fixtureRows)
                .insert(
                        "github.review_thread",
                        Map.of(
                                "id", threadId,
                                "native_id", threadId,
                                "server_id", Objects.requireNonNull(gitHub.getId()),
                                "pull_request_id", pullRequestId,
                                "node_id", "PRRT_6188",
                                "state", "RESOLVED",
                                "resolved_by_id", erasedUser));

        transactions.executeWithoutResult(status -> {
            var thread = threads.findById(threadId).orElseThrow();
            var pullRequest = pullRequestRows.findById(pullRequestId).orElseThrow();
            assertThat(thread.getResolvedBy())
                    .as("the session read P as resolver")
                    .isNotNull();
            assertThat(pullRequest.getMergedBy())
                    .as("the session read P as merger")
                    .isNotNull();
            // The erasure clears both links in its own transaction and commits while the session is still open.
            CompletableFuture.runAsync(() -> {
                        fixtureRows.update(
                                "UPDATE github.review_thread SET resolved_by_id = NULL WHERE id = ?", threadId);
                        fixtureRows.update(
                                "UPDATE github.pull_request SET merged_by_id = NULL WHERE id = ?", pullRequestId);
                    })
                    .join();
            thread.setResolvedAt(AFTER_ERASURE);
            pullRequest.setTitle("A title the session changed");
        });

        assertThat(fixtureRows.queryForMap(
                        "SELECT resolved_by_id, resolved_at FROM github.review_thread WHERE id = ?", threadId))
                .as("the resolver stays cleared and the session's change lands")
                .containsEntry("resolved_by_id", null)
                .doesNotContainEntry("resolved_at", null);
        assertThat(item(pullRequestId))
                .as("the merger stays cleared and the session's change lands")
                .containsEntry("merged_by_id", null)
                .containsEntry("title", "A title the session changed");
    }

    /**
     * The refreshes above write the merger through the upsert. Any other UPDATE that names an erased person in a link
     * column is refused too, whoever writes it: an assignee or reviewer row keeps the person it named, and a
     * merger, resolver or actor column is cleared.
     */
    @Test
    void shouldRefuseAnUpdateThatLinksAnErasedPerson() {
        long erased = user(ERASED_ID);
        long other = user(OTHER_ID);
        seedLinks(960_005L, List.of(other));
        restrict(ERASED_ID);

        for (var link : LINKS)
            fixtureRows.update(
                    "UPDATE " + link.getKey() + " SET " + link.getValue() + " = ? WHERE " + link.getValue() + " = ?",
                    erased,
                    other);

        for (var link : LINKS)
            assertThat(count(link.getKey(), link.getValue(), erased))
                    .as("the erased person's " + link.getKey())
                    .isZero();
        assertThat(count("github.issue_assignee", "user_id", other))
                .as("the assignee row keeps the other person")
                .isEqualTo(1L);
        assertThat(count("github.requested_reviewer", "user_id", other))
                .as("the reviewer row keeps the other person")
                .isEqualTo(1L);
    }

    /**
     * An entity update that sets an erased merger stores none. The row is read after the flush, inside the transaction:
     * no sweep pass can run before it commits.
     */
    @Test
    void shouldStoreNoErasedMergerThatASessionSets() {
        pullRequests.process(pullRequest(BEFORE_ERASURE), context());
        long pullRequestId = itemId(12);
        long erasedUser = userId(ERASED_ID);
        erase(erasedUser);

        transactions.executeWithoutResult(status -> {
            var pullRequest = pullRequestRows.findById(pullRequestId).orElseThrow();
            pullRequest.setMergedBy(users.findById(erasedUser).orElseThrow());
            pullRequestRows.saveAndFlush(pullRequest);
            assertThat(item(pullRequestId)).as("the update names no merger").containsEntry("merged_by_id", null);
        });
    }

    /** As above, for a review thread's resolver. */
    @Test
    void shouldStoreNoErasedResolverThatASessionSets() {
        pullRequests.process(pullRequest(BEFORE_ERASURE), context());
        long pullRequestId = itemId(12);
        long erasedUser = userId(ERASED_ID);
        long threadId = 961_880_101L;
        new SchemaRowSeeder(fixtureRows)
                .insert(
                        "github.review_thread",
                        Map.of(
                                "id",
                                threadId,
                                "native_id",
                                threadId,
                                "server_id",
                                Objects.requireNonNull(gitHub.getId()),
                                "pull_request_id",
                                pullRequestId,
                                "node_id",
                                "PRRT_6188_RESOLVER",
                                "state",
                                "UNRESOLVED"));
        erase(erasedUser);

        transactions.executeWithoutResult(status -> {
            var thread = threads.findById(threadId).orElseThrow();
            thread.setResolvedBy(users.findById(erasedUser).orElseThrow());
            thread.setResolvedAt(AFTER_ERASURE);
            threads.saveAndFlush(thread);
            assertThat(fixtureRows.queryForMap(
                            "SELECT resolved_by_id, resolved_at FROM github.review_thread WHERE id = ?", threadId))
                    .as("the update names no resolver and keeps the rest of the change")
                    .containsEntry("resolved_by_id", null)
                    .doesNotContainEntry("resolved_at", null);
        });
    }

    /**
     * A session that assigns an erased person and asks them for a review commits the rest of its work. Hibernate
     * batches both inserts (hibernate.jdbc.batch_size) and drops a batched insert's 0 row count, so the row that the
     * trigger skipped fails nothing.
     */
    @Test
    void shouldCommitASessionThatAssignsAnErasedPersonAndStoreNoRowForThem() {
        pullRequests.process(pullRequest(BEFORE_ERASURE), context());
        long pullRequestId = itemId(12);
        long erasedUser = userId(ERASED_ID);
        long otherUser = userId(OTHER_ID);
        erase(erasedUser);

        transactions.executeWithoutResult(status -> {
            var pullRequest = pullRequestRows.findById(pullRequestId).orElseThrow();
            var person = users.findById(erasedUser).orElseThrow();
            pullRequest.getAssignees().add(person);
            pullRequest.replaceRequestedReviewers(
                    Set.of(person, users.findById(otherUser).orElseThrow()), Instant.now());
            pullRequest.setTitle("A title the session changed");
            pullRequest.setAdditions(7);
        });

        assertThat(assignees(pullRequestId)).containsExactly(otherUser);
        assertThat(reviewers(pullRequestId)).containsExactly(otherUser);
        assertThat(fixtureRows.queryForObject(
                        "SELECT additions FROM github.pull_request WHERE id = ?", Integer.class, pullRequestId))
                .as("the rest of the transaction commits")
                .isEqualTo(7);
        assertThat(item(pullRequestId))
                .as("the erased author's title stays erased (#6208)")
                .containsEntry("title", "Erased work");
    }

    /**
     * The sync stores who closed work, who asked for a review and who is in a group with its own statements. The test
     * fills each column, erases the person and runs the same statements again.
     */
    @Test
    void shouldNotNameTheErasedPersonAgainWhenTheSyncStoresACloserARequesterOrAnInheritedMember() {
        issues.process(issue(BEFORE_ERASURE), context());
        pullRequests.process(pullRequest(BEFORE_ERASURE), context());
        long issueId = itemId(11);
        long pullRequestId = itemId(12);
        long erasedUser = userId(ERASED_ID);
        long otherUser = userId(OTHER_ID);
        long serverId = Objects.requireNonNull(gitHub.getId());
        long teamId = 960_100L;
        fixtureRows.update(
                "UPDATE github.issue SET state = 'CLOSED', closed_at = ? WHERE id = ?",
                Timestamp.from(CREATED),
                issueId);
        new SchemaRowSeeder(fixtureRows)
                .insert(
                        "github.team",
                        Map.of(
                                "id", teamId,
                                "server_id", serverId,
                                "native_id", teamId,
                                "organization_id",
                                        Objects.requireNonNull(repository.getOrganization())
                                                .getId(),
                                "name", "erasure-team"));
        fixtureRows.update(
                "INSERT INTO github.requested_team(pull_request_id, team_id) VALUES (?, ?)", pullRequestId, teamId);
        Runnable sync = () -> transactions.executeWithoutResult(status -> {
            workActors.closedIssue(issueId, CREATED, erasedUser);
            workActors.requestedPerson(pullRequestId, otherUser, AFTER_ERASURE, erasedUser);
            workActors.requestedTeam(pullRequestId, serverId, teamId, AFTER_ERASURE, erasedUser);
        });
        sync.run();
        assertThat(count("github.issue", "closed_by_id", erasedUser))
                .as("the closer")
                .isOne();
        assertThat(count("github.requested_reviewer", "requested_by_id", erasedUser))
                .as("the requester of a person")
                .isOne();
        assertThat(count("github.requested_team", "requested_by_id", erasedUser))
                .as("the requester of a team")
                .isOne();

        erase(erasedUser);

        assertThat(count("github.issue", "closed_by_id", erasedUser))
                .as("the erasure clears the closer")
                .isZero();
        assertThat(count("github.requested_reviewer", "requested_by_id", erasedUser))
                .as("the erasure clears the requester of a person")
                .isZero();
        assertThat(count("github.requested_team", "requested_by_id", erasedUser))
                .as("the erasure clears the requester of a team")
                .isZero();

        sync.run();

        for (String table : List.of("github.requested_reviewer", "github.requested_team")) {
            assertThat(count(table, "requested_by_id", erasedUser)).as(table).isZero();
            assertThat(fixtureRows.queryForObject(
                            "SELECT count(*) FROM " + table + " WHERE pull_request_id = ? AND requested_at = ?"
                                    + " AND requested_by_id IS NULL",
                            Long.class,
                            pullRequestId,
                            Timestamp.from(AFTER_ERASURE)))
                    .as("the later request of " + table + " stays, without a name")
                    .isOne();
        }
        assertThat(count("github.issue", "closed_by_id", erasedUser))
                .as("no closer")
                .isZero();
        assertThat(fixtureRows.queryForObject(
                        "SELECT closed_by_id FROM github.issue WHERE id = ?", Long.class, issueId))
                .as("the close of the erased person has no name")
                .isNull();
    }

    @Test
    void shouldInsertNoLinkToAnErasedPersonAndKeepALinkToAnotherPerson() {
        long erased = user(ERASED_ID);
        long other = user(OTHER_ID);
        restrict(ERASED_ID);

        // Foreign keys are not checked in replica mode; the ENABLE ALWAYS triggers still fire.
        seedLinks(960_001L, List.of(erased, other));

        assertThat(count("github.issue_assignee", "user_id", erased))
                .as("no assignee row")
                .isZero();
        assertThat(count("github.requested_reviewer", "user_id", erased))
                .as("no reviewer row")
                .isZero();
        assertThat(count("github.pull_request", "merged_by_id", erased))
                .as("no merger")
                .isZero();
        assertThat(count("github.pull_request", "author_id", erased))
                .as("the author trigger, not the merger trigger, clears the author and marks the item (#6208)")
                .isZero();
        assertThat(count("github.review_thread", "resolved_by_id", erased))
                .as("no resolver")
                .isZero();
        assertThat(count("item_event", "actor_user_id", erased))
                .as("no item event actor")
                .isZero();
        assertThat(count("item_event", "on_behalf_of_user_id", erased))
                .as("no person for whom the actor acted")
                .isZero();
        assertThat(count("item_event_change", "user_id", erased))
                .as("no person in a change")
                .isZero();
        for (var link : LINKS)
            assertThat(count(link.getKey(), link.getValue(), other))
                    .as("the other person's " + link.getKey())
                    .isEqualTo(1L);
    }

    /**
     * An erasure completed under an earlier release, which then stored the person's links again: the user row keeps its
     * tombstone, the restriction belongs to no open request, and nothing froze the links. Seeding the links before the
     * restriction reproduces that state, since the earlier release had no trigger to refuse them.
     */
    @Test
    void shouldSweepLinksThatAnEarlierReleaseStoredAgainAfterACompletedErasure() {
        long erased = user(ERASED_ID);
        long other = user(OTHER_ID);
        fixtureRows.update("UPDATE provider_user SET login = 'erased:' || id WHERE id = ?", erased);
        seedLinks(960_003L, List.of(erased, other));
        restrict(ERASED_ID);

        sweep.repairAll();

        for (var link : LINKS) {
            assertThat(count(link.getKey(), link.getValue(), erased))
                    .as("the erased person's " + link.getKey())
                    .isZero();
            assertThat(count(link.getKey(), link.getValue(), other))
                    .as("the other person's " + link.getKey())
                    .isEqualTo(1L);
        }
    }

    @Test
    void shouldSweepALinkThatRacedTheErasureAndLeaveTheOtherPersonsLinks() {
        long erased = user(ERASED_ID);
        long other = user(OTHER_ID);
        // Links stored before the restriction commits: the triggers admitted them, and no request froze them.
        seedLinks(960_002L, List.of(erased, other));
        restrict(ERASED_ID);

        sweep.repairAll();

        for (var link : LINKS) {
            assertThat(count(link.getKey(), link.getValue(), erased))
                    .as("the erased person's " + link.getKey())
                    .isZero();
            assertThat(count(link.getKey(), link.getValue(), other))
                    .as("the other person's " + link.getKey())
                    .isEqualTo(1L);
        }
        assertThat(count("github.pull_request", "author_id", erased))
                .as("the sweep also redacts the erased author's item (#6208)")
                .isZero();
        assertThat(count("github.pull_request", "author_id", other))
                .as("the other person's item keeps its author")
                .isEqualTo(1L);
        assertThat(sweep.repairAll())
                .as("a second pass finds nothing to repair")
                .isZero();
    }

    /**
     * A refresh drops the erased reviewer while another transaction, as the sweep can, deletes the same row first. The
     * refresh still commits: an already deleted reviewer row is not an error.
     */
    @Test
    void shouldCommitARefreshThatDropsAReviewerAnotherTransactionDeletedFirst() throws Exception {
        pullRequests.process(pullRequest(BEFORE_ERASURE), context());
        long pullRequestId = itemId(12);
        long erasedUser = userId(ERASED_ID);
        // Deleted before the restriction commits: a sweep pass that the seed woke finds nothing to repair before this
        // delete, so the row is still there to delete.
        var deletion = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(fixtureRows.update(
                                "DELETE FROM github.requested_reviewer WHERE pull_request_id = ? AND user_id = ?",
                                pullRequestId,
                                erasedUser))
                        .isEqualTo(1));
        // The erasure is admitted; the sweep has not repaired the reviewer row yet.
        restrict(ERASED_ID);

        var refreshPid = new AtomicInteger();
        var refresh =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> transactions.executeWithoutResult(status -> {
                    refreshPid.set(Objects.requireNonNull(
                            fixtureRows.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    pullRequests.process(pullRequest(AFTER_ERASURE), context());
                })));
        // The refresh itself must wait for the holder, directly or behind a sweep pass that reached the row first.
        // Either way its delete then finds the row gone.
        await().atMost(Duration.ofSeconds(20))
                .until(() -> refresh.isDone() || (refreshPid.get() != 0 && deletion.blocks(refreshPid.get())));
        deletion.commitAfter(
                refresh,
                () -> assertThat(refresh)
                        .as("the refresh waits for the deleted row")
                        .isNotDone());
        refresh.get(30, TimeUnit.SECONDS);

        assertThat(reviewers(pullRequestId)).containsExactly(userId(OTHER_ID));
        assertThat(fixtureRows.queryForObject(
                        "SELECT updated_at = CAST(? AS timestamptz) FROM github.pull_request WHERE id = ?",
                        Boolean.class,
                        AFTER_ERASURE.toString(),
                        pullRequestId))
                .as("the refresh committed")
                .isTrue();
    }

    private ProcessingContext context() {
        return ProcessingContext.forSync(workspace.getId(), repository, IdentityProviderType.GITHUB);
    }

    private Stream<PersonDataContributor> stores() {
        return Stream.concat(tools.stream().flatMap(tool -> tool.stores().stream()), catalog.contributors().stream());
    }

    // Installs the restriction an admitted erasure writes, then runs the erasure's own SCM link and user stores.
    private void erase(long userId) {
        var identity = new PersonIdentity(Objects.requireNonNull(gitHub.getId()), Long.toString(ERASED_ID), null);
        PersonScope scope = new PersonScope(null, List.of(identity), List.of(userId));
        transactions.executeWithoutResult(status -> {
            fixtureRows.update(
                    "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)"
                            + " VALUES (?,?,?,'','ERASED')",
                    UUID.randomUUID(),
                    gitHub.getId(),
                    Long.toString(ERASED_ID));
            List<PersonDataContributor> stores = stores().filter(store -> LINK_STORES.contains(store.store()))
                    .toList();
            assertThat(stores).hasSize(LINK_STORES.size());
            owners.ofPerson(scope.accountId(), scope.identities());
            for (PersonDataContributor store : stores) {
                personRows.eraseStillMatching(
                        StillMatchingErasure.class.cast(store), personRows.select(store, scope), scope);
            }
        });
    }

    private GitHubIssueDTO issue(Instant updatedAt) {
        return new GitHubIssueDTO(
                9611L,
                null,
                "I_9611",
                11,
                "The erased person's issue title",
                "The erased person's issue body",
                "open",
                null,
                "https://github.com/erasure-org/repo/issues/11",
                0,
                CREATED,
                updatedAt,
                null,
                false,
                person(ERASED_ID, "erased-person"),
                List.of(person(ERASED_ID, "erased-person"), person(OTHER_ID, "other-person")),
                null,
                null,
                null,
                null,
                null,
                null);
    }

    private GitHubPullRequestDTO pullRequest(Instant updatedAt) {
        return new GitHubPullRequestDTO(
                9612L,
                null,
                "PR_9612",
                12,
                "The erased person's pull request title",
                "The erased person's pull request body",
                "closed",
                "https://github.com/erasure-org/repo/pull/12",
                CREATED,
                updatedAt,
                BEFORE_ERASURE,
                BEFORE_ERASURE,
                person(ERASED_ID, "erased-person"),
                null,
                false,
                true,
                null,
                false,
                0,
                0,
                0,
                1,
                0,
                0,
                person(ERASED_ID, "erased-person"),
                List.of(person(ERASED_ID, "erased-person"), person(OTHER_ID, "other-person")),
                List.of(person(ERASED_ID, "erased-person"), person(OTHER_ID, "other-person")),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                null,
                null,
                null,
                null);
    }

    private static GitHubUserDTO person(long nativeId, String login) {
        return new GitHubUserDTO(nativeId, nativeId, login, null, "https://github.com/" + login, null, null);
    }

    /** Each link table and the column that names the person. */
    private static final List<Map.Entry<String, String>> LINKS = List.of(
            Map.entry("github.issue_assignee", "user_id"),
            Map.entry("github.pull_request_assignee", "user_id"),
            Map.entry("github.requested_reviewer", "user_id"),
            Map.entry("github.requested_reviewer", "requested_by_id"),
            Map.entry("github.requested_team", "requested_by_id"),
            Map.entry("github.pull_request", "merged_by_id"),
            Map.entry("github.pull_request", "closed_by_id"),
            Map.entry("github.issue", "closed_by_id"),
            Map.entry("github.review_thread", "resolved_by_id"),
            Map.entry("item_event", "actor_user_id"),
            Map.entry("item_event", "on_behalf_of_user_id"),
            Map.entry("item_event_change", "user_id"));

    private Map<String, Object> change(UUID event, long person) {
        return Map.of(
                "event_id",
                event,
                "workspace_id",
                workspace.getId(),
                "n",
                1,
                "field",
                "assignee",
                "side",
                "NEW",
                "user_id",
                person);
    }

    /** The sweep finds every erased person whose only link is an item event, whatever the event says of the person. */
    @ParameterizedTest
    @CsvSource({"item_event,actor_user_id", "item_event,on_behalf_of_user_id", "item_event_change,user_id"})
    void shouldSweepErasedPeopleWhoseOnlyLinkIsAnItemEvent(String table, String column) {
        List<Long> erased = List.of(user(ERASED_ID), user(OTHER_ID));
        seedTombstoned(erased, table, column);
        restrict(ERASED_ID);
        restrict(OTHER_ID);

        // A scheduled pass can repair the rows first, so only the rows are asserted, not this pass's count.
        sweep.repairAll();
        for (long person : erased)
            assertThat(count(table, column, person))
                    .as("this link alone makes each person a candidate")
                    .isZero();
    }

    /** Only the first read of the item events fails, so nothing but the lost actor read can fail the pass. */
    @Test
    void shouldFailAPassThatCouldNotReadTheActorsAfterItRepairedTheOtherPeople() {
        long actor = user(ERASED_ID);
        long restored = user(OTHER_ID);
        seedTombstoned(List.of(actor), "item_event", "actor_user_id");
        restrict(ERASED_ID);
        restrict(OTHER_ID);
        var itemEventReads = spy(new NamedParameterJdbcTemplate(jdbc));
        doThrow(new DataAccessResourceFailureException("The item events cannot be read"))
                .doCallRealMethod()
                .when(itemEventReads)
                .query(anyString(), anyMap(), ArgumentMatchers.<RowMapper<Object>>any());
        var interrupted = new ScmRestrictedIdentitySweep(
                jdbc,
                catalog,
                new ItemEventPersonDataCatalog(itemEventReads, mapper, places),
                tools,
                personRows,
                owners,
                requestRows,
                transactionManager,
                new SimpleMeterRegistry(),
                Clock.systemUTC());

        assertThatThrownBy(interrupted::repairAll)
                .as("a pass that does not know the actors did not finish")
                .isInstanceOf(IllegalStateException.class);
        assertThat(fixtureRows.queryForObject("SELECT login FROM provider_user WHERE id = ?", String.class, restored))
                .as("the pass still repairs the people that it found without the item events")
                .isEqualTo("erased:" + restored);

        interrupted.repairAll();

        assertThat(count("item_event", "actor_user_id", actor))
                .as("the next pass reads the actors again")
                .isZero();
    }

    /** People whose mirror row is erased already, each still named by one item event. */
    private void seedTombstoned(List<Long> people, String table, String column) {
        OrganizationJobs.workspace(workspace.getId())
                .run(() -> transactions.executeWithoutResult(status -> {
                    fixtureRows.execute("SET LOCAL session_replication_role = 'replica'");
                    var rows = new SchemaRowSeeder(fixtureRows);
                    for (long person : people) {
                        fixtureRows.update("UPDATE provider_user SET login = 'erased:' || id WHERE id = ?", person);
                        var event = UUID.randomUUID();
                        var facts = new HashMap<String, Object>(Map.of(
                                "id",
                                event,
                                "workspace_id",
                                workspace.getId(),
                                "name",
                                "merged",
                                "found_by",
                                "WEBHOOK",
                                "item_version",
                                "v" + person));
                        if (table.equals("item_event")) facts.put(column, person);
                        rows.insert("item_event", facts);
                        if (table.equals("item_event_change")) rows.insert(table, change(event, person));
                    }
                }));
    }

    @Test
    void shouldLeaveReassignedEventsInEachWorkspaceAndClearOnlyTheUnchangedActors(
            @Autowired ItemEventPersonDataCatalog events) {
        long erased = user(ERASED_ID);
        long other = user(OTHER_ID);
        var second = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("second-actor"));
        var scope = new PersonScope(null, List.of(), List.of(erased));
        var store = events.contributors().stream()
                .filter(row -> row.store().equals("item_event"))
                .findFirst()
                .orElseThrow();
        var ids = List.of(workspace.getId(), second.getId());
        transactions.executeWithoutResult(status -> {
            fixtureRows.execute("SET LOCAL session_replication_role = 'replica'");
            var rows = new SchemaRowSeeder(fixtureRows);
            for (long id : ids) {
                owners.inWorkspaceJob(id, () -> {
                    for (String version : List.of("moved", "unchanged")) {
                        rows.insert(
                                "item_event",
                                Map.of(
                                        "id",
                                        UUID.randomUUID(),
                                        "workspace_id",
                                        id,
                                        "actor_user_id",
                                        erased,
                                        "name",
                                        "merged",
                                        "found_by",
                                        "WEBHOOK",
                                        "item_version",
                                        version));
                    }
                });
            }
            owners.ofPerson(scope.accountId(), scope.identities());
            var selected = personRows.select(store, scope);
            assertThat(selected.rows()).hasSize(4);
            places.inOwnWorkspaces(id -> {
                if (ids.contains(id))
                    assertThat(fixtureRows.update(
                                    "UPDATE item_event SET actor_user_id=? WHERE workspace_id=? AND item_version='moved'",
                                    other,
                                    id))
                            .isOne();
            });
            assertThat(personRows.eraseStillMatching(StillMatchingErasure.class.cast(store), selected, scope))
                    .isEqualTo(2);
            places.inOwnWorkspaces(id -> {
                if (ids.contains(id))
                    assertThat(fixtureRows.queryForList(
                                    "SELECT actor_user_id FROM item_event WHERE workspace_id=? ORDER BY item_version",
                                    Long.class,
                                    id))
                            .containsExactly(other, null);
            });
        });
    }

    /**
     * The sweep selects by person and erases by row key: a row that moved to another person meanwhile stays. The
     * restriction commits only with the erasure, so no scheduled pass sees it first.
     */
    @Test
    void shouldLeaveARowThatMovedToAnotherPersonBetweenSelectionAndErasure() {
        long erased = user(ERASED_ID);
        long other = user(OTHER_ID);
        seedLinks(960_004L, List.of(erased));
        var identity = new PersonIdentity(Objects.requireNonNull(gitHub.getId()), Long.toString(ERASED_ID), null);
        var scope = new PersonScope(null, List.of(identity), List.of(erased));
        PersonDataContributor merger = stores().filter(store -> store.store().equals("github.pull_request_merger"))
                .findFirst()
                .orElseThrow();

        long erasedRows = Objects.requireNonNull(transactions.execute(status -> {
            restrict(ERASED_ID);
            owners.ofPerson(scope.accountId(), scope.identities());
            var selected = personRows.select(merger, scope);
            assertThat(selected.rows())
                    .as("the erased person's merger row is selected")
                    .hasSize(1);
            fixtureRows.update("UPDATE github.pull_request SET merged_by_id = ? WHERE merged_by_id = ?", other, erased);
            return personRows.eraseStillMatching(StillMatchingErasure.class.cast(merger), selected, scope);
        }));

        assertThat(erasedRows).isZero();
        assertThat(count("github.pull_request", "merged_by_id", other))
                .as("the other person stays the merger")
                .isEqualTo(1L);
    }

    /** The person only reviewed the pull request of another person, and two workspaces imported it. */
    @Test
    void shouldTakeTheErasedReviewerOutOfEveryImportOfAnotherPersonsPullRequest() {
        long erased = user(ERASED_ID);
        long other = user(OTHER_ID);
        long pullRequest = 960_005L;
        seedReview(pullRequest, other, erased);
        var second = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("second-review"));
        var imports = List.of(selectPull(workspace.getId(), pullRequest), selectPull(second.getId(), pullRequest));
        var author = new PersonIdentity(Objects.requireNonNull(gitHub.getId()), Long.toString(OTHER_ID), null);
        var reviewer = new PersonIdentity(Objects.requireNonNull(gitHub.getId()), Long.toString(ERASED_ID), null);
        for (var item : imports) assertThat(peopleOf(item, pullRequest)).containsExactlyInAnyOrder(author, reviewer);

        restrict(ERASED_ID);
        sweep.repairAll();

        assertThat(count("github.review", "author_id", erased)).isZero();
        for (var item : imports) {
            assertThat(peopleOf(item, pullRequest)).containsExactly(author);
            assertThat(peopleOf(selectPull(item.workspaceId(), pullRequest), pullRequest))
                    .containsExactly(author);
        }
    }

    private List<PersonIdentity> peopleOf(ItemRef item, long sourceId) {
        return OrganizationJobs.workspace(item.workspaceId())
                .call(() -> transactions.execute(status -> people.identitiesForSource(
                        item.workspaceId(), item.kind().value(), sourceId)));
    }

    private ItemRef selectPull(long workspaceId, long pullRequest) {
        var root = new ItemKind(ItemKind.GITHUB_REPOSITORY);
        long connection = WorkFixtures.active(workspaceId, root);
        var parent = StoredWorkFixtures.selectPlace(workspaceId, connection, repository.getId());
        return StoredWorkFixtures.selectWork(workspaceId, parent.itemId(), pullRequest);
    }

    private void seedReview(long pullRequest, long author, long reviewer) {
        long provider = Objects.requireNonNull(gitHub.getId());
        long source = Objects.requireNonNull(repository.getId());
        transactions.executeWithoutResult(status -> {
            fixtureRows.execute("SET LOCAL session_replication_role = 'replica'");
            var rows = new SchemaRowSeeder(fixtureRows);
            rows.insert(
                    "github.pull_request",
                    Map.ofEntries(
                            Map.entry("id", pullRequest),
                            Map.entry("state", "OPEN"),
                            Map.entry("number", 5),
                            Map.entry("title", "Another person's pull request"),
                            Map.entry("native_id", pullRequest),
                            Map.entry("server_id", provider),
                            Map.entry("repository_id", source),
                            Map.entry("author_id", author)));
            rows.insert(
                    "github.review",
                    Map.of(
                            "id",
                            pullRequest,
                            "native_id",
                            pullRequest,
                            "server_id",
                            provider,
                            "pull_request_id",
                            pullRequest,
                            "state",
                            "APPROVED",
                            "author_id",
                            reviewer,
                            "submitted_at",
                            Timestamp.from(CREATED)));
        });
    }

    /** One row per link table for each person. The replica role stops the triggers that derive other rows. */
    private void seedLinks(long item, List<Long> people) {
        fixtureSql.transactionsOf(workspace.getId()).executeWithoutResult(status -> {
            fixtureRows.execute("SET LOCAL session_replication_role = 'replica'");
            var rows = new SchemaRowSeeder(fixtureRows);
            long server = Objects.requireNonNull(gitHub.getId());
            // Row security admits a link only if it can read both ends.
            for (String parent : List.of("github.issue", "github.pull_request"))
                rows.insert(
                        parent,
                        Map.of(
                                "id",
                                item,
                                "state",
                                "OPEN",
                                "number",
                                // An issue and a pull request of one repository never share a number.
                                (int) (item % 100_000) + (parent.equals("github.issue") ? 100_000 : 200_000),
                                "native_id",
                                item,
                                "server_id",
                                server,
                                "repository_id",
                                Objects.requireNonNull(repository.getId())));
            for (long person : people) {
                rows.insert(
                        "github.team",
                        Map.of(
                                "id",
                                person,
                                "native_id",
                                person,
                                "server_id",
                                server,
                                "organization_id",
                                Objects.requireNonNull(repository.getOrganization())
                                        .getId()));
                rows.insert("github.issue_assignee", Map.of("issue_id", item, "user_id", person));
                rows.insert("github.pull_request_assignee", Map.of("pull_request_id", item, "user_id", person));
                // An issue that the person closed. Its ID and number are apart from those of the pull request.
                rows.insert(
                        "github.issue",
                        Map.ofEntries(
                                Map.entry("id", person + ISSUE_OFFSET),
                                Map.entry("state", "CLOSED"),
                                Map.entry("number", (int) (person % 100_000) + 100_000),
                                Map.entry("native_id", person + ISSUE_OFFSET),
                                Map.entry("server_id", Objects.requireNonNull(gitHub.getId())),
                                Map.entry("repository_id", Objects.requireNonNull(repository.getId())),
                                Map.entry("closed_by_id", person)));
                rows.insert(
                        "github.requested_reviewer",
                        Map.of("pull_request_id", item, "user_id", person, "requested_by_id", person));
                rows.insert(
                        "github.requested_team",
                        Map.of("pull_request_id", item, "team_id", person, "requested_by_id", person));
                rows.insert(
                        "github.pull_request",
                        Map.ofEntries(
                                Map.entry("id", person),
                                Map.entry("state", "MERGED"),
                                Map.entry("number", (int) (person % 100_000)),
                                Map.entry("native_id", person),
                                Map.entry("server_id", Objects.requireNonNull(gitHub.getId())),
                                Map.entry("repository_id", Objects.requireNonNull(repository.getId())),
                                Map.entry("merged_by_id", person),
                                Map.entry("closed_by_id", person),
                                Map.entry("author_id", person)));
                rows.insert(
                        "github.review_thread",
                        Map.of(
                                "id",
                                person,
                                "state",
                                "RESOLVED",
                                "native_id",
                                person,
                                "server_id",
                                Objects.requireNonNull(gitHub.getId()),
                                "resolved_by_id",
                                person));
                var event = UUID.randomUUID();
                rows.insert(
                        "item_event",
                        Map.of(
                                "id",
                                event,
                                "workspace_id",
                                workspace.getId(),
                                "name",
                                "merged",
                                "found_by",
                                "WEBHOOK",
                                "item_version",
                                "v" + person,
                                "actor_user_id",
                                person,
                                "on_behalf_of_user_id",
                                person));
                rows.insert("item_event_change", change(event, person));
            }
        });
    }

    private long user(long nativeId) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "INSERT INTO provider_user(provider_user_key,server_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                gitHub.getId(),
                "links-" + nativeId));
    }

    private void restrict(long nativeId) {
        fixtureRows.update(
                "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                gitHub.getId(),
                Long.toString(nativeId));
    }

    private long count(String table, String column, long userId) {
        return OrganizationJobs.workspace(workspace.getId())
                .call(() -> Objects.requireNonNull(fixtureRows.queryForObject(
                        "SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Long.class, userId)));
    }

    private long itemId(int number) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT id FROM github.pull_request WHERE repository_id=? AND number=?"
                        + " UNION ALL SELECT id FROM github.issue WHERE repository_id=? AND number=?",
                Long.class,
                repository.getId(),
                number,
                repository.getId(),
                number));
    }

    private long userId(long nativeId) {
        return users.findByNativeIdAndServerId(nativeId, Objects.requireNonNull(gitHub.getId()))
                .map(ProviderUser::getId)
                .orElseThrow();
    }

    private Map<String, @Nullable Object> item(long id) {
        return fixtureRows.queryForMap(
                "SELECT author_id,merged_by_id,title,body,html_url FROM github.pull_request WHERE id=?"
                        + " UNION ALL SELECT author_id,NULL::bigint,title,body,html_url FROM github.issue WHERE id=?",
                id,
                id);
    }

    private List<@Nullable Long> assignees(long itemId) {
        return fixtureRows.queryForList(
                "SELECT user_id FROM github.issue_assignee WHERE issue_id=?"
                        + " UNION ALL SELECT user_id FROM github.pull_request_assignee WHERE pull_request_id=?",
                Long.class,
                itemId,
                itemId);
    }

    private List<@Nullable Long> reviewers(long itemId) {
        return fixtureRows.queryForList(
                "SELECT user_id FROM github.requested_reviewer WHERE pull_request_id=?", Long.class, itemId);
    }
}
