package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.activity.overview.ScmWorkDetail;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator.Permission;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReaderListing;
import de.tum.cit.aet.hephaestus.work.spi.RepositorySyncScope;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.work.workspace.adapter.RepositorySyncTargets;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofReason;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Who reads a monitored repository, from the listings that a sync records, on GitHub and on GitLab. */
class RepositoryReadAccessIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private RepositoryReadAccess access;

    @Autowired
    private RepositorySyncTargets syncTargets;

    @Autowired
    private RepositorySyncScope syncScope;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private JdbcTemplate jdbc;

    private final AtomicLong nativeIds = new AtomicLong(310_000);

    private IdentityProvider provider = new IdentityProvider();
    private Workspace workspace = new Workspace();
    private User reader = new User();

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldFollowTheLastCompleteListingOfAPrivateRepository(IdentityProviderType type) {
        connect(type);
        Repository repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);
        assertThat(confirmed()).as("no listing yet").isEmpty();

        listed(workspace, repository, reader);
        assertThat(confirmed()).as("a listing that names the reader").containsExactly(repository.getId());

        listed(workspace, repository);
        assertThat(confirmed()).as("the next listing, without the reader").isEmpty();
    }

    /** An invited group's member is no collaborator and has no mirrored role, but GitLab lets them read the work. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldConfirmAReaderWhomOnlyTheListingOfReadersNames(IdentityProviderType type) {
        connect(type);
        Repository repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);

        WorkspaceTestFixtures.completeListing(jdbc, id(repository), Duration.ZERO, Map.of());
        listed(workspace, repository, reader);

        assertThat(confirmed()).containsExactly(repository.getId());
    }

    /** A grant that the listing does not name yet, such as one that came through a webhook, waits for the next one. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNotTakeAStoredCollaboratorForAReaderOfAPrivateRepository(IdentityProviderType type) {
        connect(type);
        Repository repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);

        WorkspaceTestFixtures.completeListing(
                jdbc, id(repository), Duration.ZERO, Map.of(id(reader), Permission.WRITE));
        listed(workspace, repository);

        assertThat(confirmed()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldForgetAReaderWhomTheProviderRemovedSinceTheListing(IdentityProviderType type) {
        connect(type);
        Repository left = repository(Repository.Visibility.PRIVATE);
        Repository kept = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, left);
        monitor(workspace, kept);
        listed(workspace, left, reader);
        listed(workspace, kept, reader);

        syncScope.recordReaderRemoved(
                Objects.requireNonNull(provider.getId()), reader.getNativeId(), List.of(left.getNativeId()));

        assertThat(confirmed()).containsExactly(kept.getId());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldConfirmNobodyFromAnOldListingOrOneThatStoppedOrWasRefused(IdentityProviderType type) {
        connect(type);
        Repository old = repository(Repository.Visibility.PRIVATE);
        Repository stopped = repository(Repository.Visibility.PRIVATE);
        Repository refused = repository(Repository.Visibility.PRIVATE);
        RepositoryToMonitor monitorOfOld = monitor(workspace, old);
        RepositoryToMonitor monitorOfStopped = monitor(workspace, stopped);
        RepositoryToMonitor monitorOfRefused = monitor(workspace, refused);
        listed(workspace, old, reader);
        listed(workspace, stopped, reader);
        listed(workspace, refused, reader);
        assertThat(confirmed()).containsExactlyInAnyOrder(old.getId(), stopped.getId(), refused.getId());

        jdbc.update(
                "UPDATE repository_to_monitor SET readers_synced_at = now() - interval '49 hours' WHERE id = ?",
                monitorOfOld.getId());
        record(monitorOfStopped, new ReaderListing.Stopped(ProofReason.LISTING_INCOMPLETE));
        record(monitorOfRefused, new ReaderListing.NotListable());

        assertThat(confirmed()).isEmpty();
    }

    /** Each workspace reads with its own credential, so another workspace's listing proves nothing here. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldNotUseTheListingOfAnotherWorkspace(IdentityProviderType type) {
        connect(type);
        Repository repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);
        Workspace other = createWorkspace("other-readers", "Other readers", "other-readers", AccountType.ORG, reader);
        connectActivitySource(other, provider);
        monitor(other, repository);

        listed(other, repository, reader);

        assertThat(confirmed()).as("the workspace without a listing").isEmpty();
        assertThat(access.confirmedFor(id(other), accountId(reader))).containsExactly(repository.getId());
    }

    /** Shared activity shows a repository only when every member reads it. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldConfirmForSeveralAccountsOnlyWhereTheListingNamesThemAll(IdentityProviderType type) {
        connect(type);
        User second = user("second-reader");
        ensureMembership(workspace, second, Membership.WorkspaceRole.MEMBER);
        Repository both = repository(Repository.Visibility.PRIVATE);
        Repository one = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, both);
        monitor(workspace, one);
        listed(workspace, both, reader, second);
        listed(workspace, one, reader);
        List<Long> accounts = List.of(accountId(reader), accountId(second));

        assertThat(access.confirmedForAll(id(workspace), List.of(id(both), id(one)), () -> accounts))
                .containsExactly(both.getId());
    }

    /** No listing names every reader of an internal repository, but each listed collaborator is one of them. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepTheCollaboratorListForAnInternalRepository(IdentityProviderType type) {
        connect(type);
        Repository named = repository(Repository.Visibility.INTERNAL);
        Repository other = repository(Repository.Visibility.INTERNAL);
        record(monitor(workspace, named), new ReaderListing.NotListable());
        record(monitor(workspace, other), new ReaderListing.NotListable());
        WorkspaceTestFixtures.completeListing(jdbc, id(named), Duration.ZERO, Map.of(id(reader), Permission.WRITE));
        WorkspaceTestFixtures.completeListing(jdbc, id(other), Duration.ZERO, Map.of());

        assertThat(confirmed()).containsExactly(named.getId());

        long source = WorkspaceTestFixtures.sourceId(id(workspace));
        assertThat(repositories.isMonitoredOnConnection(id(workspace), source, id(named)))
                .isTrue();
        jdbc.update(
                "UPDATE repository_to_monitor SET proof_access_generation=proof_access_generation+1"
                        + " WHERE workspace_id=? AND native_id=?",
                id(workspace),
                named.getNativeId());
        assertThat(confirmed())
                .as("a recent collaborator list cannot restore a quarantined monitor")
                .isEmpty();
        assertThat(repositories.isMonitoredOnConnection(id(workspace), source, id(named)))
                .isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldCountOnlyReadableHistoryOnThisImportAndStopOnRevocation(
            IdentityProviderType type,
            @Autowired PullRequestRepository pulls,
            @Autowired ItemIndexService index,
            @Autowired ScmReferences references,
            @Autowired ScmWorkDetail details,
            @Autowired SqlReadMeasurement reads) {
        connect(type);
        var repo = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repo);
        listed(workspace, repo, reader);
        var merger = user("merger");
        long space = id(workspace);
        long account = accountId(reader);
        long connection = WorkspaceTestFixtures.sourceId(space);
        var root = index.importRoot(new ItemRegistration(space, ScmItemEvents.REPOSITORY, id(repo), null), connection);
        var work = new PullRequest();
        work.setNativeId(nativeIds.incrementAndGet());
        work.setProviderId(repo.getProviderId());
        work.setRepository(repo);
        work.setAuthor(reader);
        work.setNumber(42);
        work.setTitle("Restore the route");
        work.setBody("Read the route from the URL.");
        work.setState(Issue.State.MERGED);
        var merged = Instant.parse("2026-03-04T12:00:00Z");
        work.setMergedBy(merger);
        work.setMergedAt(merged);
        work.setMergeCommitSha("c".repeat(40));
        work.setMergeable(true);
        work.getAssignees().add(merger);
        String revision = "a".repeat(40);
        work.setHeadRefOid(revision);
        work.observeHeadChecks("b".repeat(40), CheckState.SUCCESS, true, merged);
        if (type == IdentityProviderType.GITLAB) {
            var counts = new HeadPipelineDetails.Counts(5, 2, 1, 1, 1);
            work.setHeadPipelineDetails(new HeadPipelineDetails(
                    revision,
                    "/" + repo.getNameWithOwner() + "/-/pipelines/31",
                    List.of(),
                    true,
                    new HeadPipelineDetails.Report(
                            counts, false, List.of(new HeadPipelineDetails.Suite("unit", counts)))));
        }
        var stored = pulls.saveAndFlush(work);
        var item = index.upsert(new ItemRegistration(space, ScmItemEvents.PULL_REQUEST, stored.getId(), root.itemId()));
        var page = references.page(space).onConnection(connection);
        var place = page.repository(repo.getProviderId(), id(repo), repo.getNameWithOwner(), repo.getHtmlUrl());
        var ref = (ProviderReference.Visible)
                page.work(repo.getProviderId(), stored.getId(), item.kind(), 42, stored.getTitle(), null, false, place);
        var other = createWorkspace("second", "Second", "second", AccountType.ORG, reader);
        connectActivitySource(other, provider);
        monitor(other, repo);
        listed(other, repo, reader);
        for (var target : List.of(workspace, other)) {
            jdbc.update(
                    """
                INSERT INTO activity_event(id,workspace_id,connection_id,event_key,event_type,occurred_at,
                    actor_id,repository_id,target_type,target_id)
                VALUES (gen_random_uuid(),?,?, 'merge','PULL_REQUEST_MERGED',CAST(? AS timestamptz),?,?,'pull_request',?)
                """,
                    id(target),
                    WorkspaceTestFixtures.sourceId(id(target)),
                    merged.toString(),
                    id(reader),
                    id(repo),
                    stored.getId());
        }
        var one = reads.measure(() -> details.read(item, account, ref, revision).orElseThrow());
        assertThat(one.value().work().checks()).isNull();
        assertThat(one.value().testReport()).isNull();
        assertThat(one.value().work().createdAt()).isNull();
        assertThat(one.value().assignees()).extracting(UserInfoDTO::id).containsExactly(merger.getId());
        assertThat(one.value().closedBy()).isNull();
        assertThat(one.value().milestone()).isNull();
        var merge = Objects.requireNonNull(one.value().merge());
        assertThat(merge.mergedAt()).isEqualTo(merged);
        assertThat(Objects.requireNonNull(merge.mergedBy()).id()).isEqualTo(merger.getId());
        assertThat(merge.mergeCommitSha()).isEqualTo("c".repeat(40));
        assertThat(merge.mergeable()).isTrue();
        assertThat(merge.mergeStateStatus()).isNull();
        // No mirror and no count from the tool: the commits are not known, which is not "no commits".
        var commits = Objects.requireNonNull(one.value().commits());
        assertThat(commits.total()).isNull();
        assertThat(commits.commits()).isEmpty();
        assertThat(commits.partial()).isTrue();
        assertThat(one.value().history()).singleElement().satisfies(event -> {
            assertThat(event.kind()).isEqualTo("PULL_REQUEST_MERGED");
            assertThat(event.id()).isEqualTo("pull_request:" + stored.getId());
            assertThat(Objects.requireNonNull(event.actor()).id())
                    .isEqualTo(merger.getId().toString());
        });

        jdbc.update(
                """
            WITH notes AS (
              INSERT INTO issue_comment(native_id,provider_id,author_id,issue_id,body,created_at)
              SELECT 900000+n,?,?,?,'Note '||n, CAST(? AS timestamptz) - n*interval '1 minute'
              FROM generate_series(1,101) n RETURNING id,created_at,author_id
            )
            INSERT INTO activity_event(id,workspace_id,connection_id,event_key,event_type,occurred_at,
                actor_id,repository_id,target_type,target_id)
            SELECT gen_random_uuid(),?,?,'note-'||id,'COMMENT_CREATED',created_at,author_id,?,'issue_comment',id FROM notes
            """, repo.getProviderId(), id(merger), stored.getId(), merged.toString(), space, connection, id(repo));
        if (type == IdentityProviderType.GITLAB) {
            stored.observeHeadChecks(revision, CheckState.FAILURE, true, merged.plusSeconds(1));
            pulls.saveAndFlush(stored);
        }
        var many =
                reads.measure(() -> details.read(item, account, ref, revision).orElseThrow());
        if (type == IdentityProviderType.GITLAB) {
            var report = Objects.requireNonNull(many.value().testReport());
            assertThat(report.sha()).isEqualTo(revision);
            assertThat(report.total()).isEqualTo(5);
            assertThat(report.suites()).singleElement().satisfies(suite -> {
                assertThat(suite.name()).isEqualTo("unit");
                assertThat(suite.passed()).isEqualTo(2);
                assertThat(suite.failed()).isOne();
                assertThat(suite.skipped()).isOne();
                assertThat(suite.errors()).isOne();
            });
        }
        assertThat(many.cost().statements()).isEqualTo(one.cost().statements());
        assertThat(many.value().history()).hasSize(100);
        assertThat(many.value().history().get(1))
                .extracting(SourceOccurrenceDTO::kind, SourceOccurrenceDTO::text)
                .containsExactly("COMMENTED", "Note 1");
        assertThat(many.value().omitted()).isEqualTo(2);
        var thread =
                jdbc.queryForObject("""
                INSERT INTO pull_request_review_thread(native_id,provider_id,pull_request_id,state,outdated)
                VALUES (?,?,?,'RESOLVED',false) RETURNING id
                """, Long.class, nativeIds.incrementAndGet(), repo.getProviderId(), stored.getId());
        long submitted = review(stored, "COMMENTED");
        long pending = review(stored, "PENDING");
        // On GitHub, Turn 3 belongs to a review that its author did not submit. Turn 4 belongs to no stored review.
        // GitLab has no unsubmitted reviews, so there Turn 3 belongs to none either.
        for (int i = 0; i < 5; i++) {
            long owner = i == 2 ? id(other) : space;
            var comment = jdbc.queryForObject(
                    """
                    WITH note AS (
                        INSERT INTO pull_request_review_comment(native_id,provider_id,pull_request_id,thread_id,
                            author_id,created_at,line,original_line,path,side,commit_id,body)
                        VALUES (?,?,?,?,?,CAST(? AS timestamptz),7,4,'Route.java','LEFT',?,?)
                        RETURNING id,created_at,author_id
                    )
                    INSERT INTO activity_event(id,workspace_id,connection_id,event_key,event_type,occurred_at,
                        actor_id,repository_id,target_type,target_id)
                    SELECT gen_random_uuid(),?,?,'discussion-'||id,'REVIEW_COMMENT_CREATED',created_at,
                        author_id,?,'review_comment',id FROM note RETURNING target_id
                    """,
                    Long.class,
                    nativeIds.incrementAndGet(),
                    repo.getProviderId(),
                    stored.getId(),
                    thread,
                    id(reader),
                    merged.plusSeconds(i + 1).toString(),
                    revision,
                    "Turn " + i,
                    owner,
                    WorkspaceTestFixtures.sourceId(owner),
                    id(repo));
            if (i == 0) {
                jdbc.update("UPDATE pull_request_review_thread SET root_comment_id=? WHERE id=?", comment, thread);
            }
            if (i < 3 || (i == 3 && type == IdentityProviderType.GITHUB)) {
                jdbc.update(
                        "UPDATE pull_request_review_comment SET review_id=? WHERE id=?",
                        i == 3 ? pending : submitted,
                        comment);
            }
        }
        var shown = type == IdentityProviderType.GITHUB
                ? List.of("Turn 0", "Turn 1")
                : List.of("Turn 0", "Turn 1", "Turn 3", "Turn 4");
        assertThat(details.read(item, account, ref, revision).orElseThrow().history())
                .extracting(SourceOccurrenceDTO::text)
                .containsAll(shown)
                .doesNotContain(
                        type == IdentityProviderType.GITHUB
                                ? new String[] {"Turn 2", "Turn 3", "Turn 4"}
                                : new String[] {"Turn 2"});
        // The Mentor finds a thread by the id of the tool, so the page names it by the same one.
        jdbc.update("UPDATE pull_request_review_thread SET node_id='PRRT_7' WHERE id=?", thread);
        var discussions =
                details.read(item, account, ref, revision).orElseThrow().discussions();
        assertThat(discussions.partial()).isFalse();
        assertThat(discussions.threads()).singleElement().satisfies(discussion -> {
            assertThat(discussion.id()).isEqualTo("PRRT_7");
            assertThat(discussion.resolved()).isTrue();
            assertThat(discussion.outdated()).isFalse();
            var position = Objects.requireNonNull(discussion.anchor());
            assertThat(position.sha()).isEqualTo(revision);
            assertThat(position.path()).isEqualTo("Route.java");
            assertThat(position.side().name()).isEqualTo("LEFT");
            assertThat(position.line()).isEqualTo(7);
            assertThat(discussion.comments()).extracting(reply -> reply.body()).containsExactlyElementsOf(shown);
        });
        jdbc.update("UPDATE pull_request_review_comment SET side='UNKNOWN' WHERE thread_id=?", thread);
        assertThat(details.read(item, account, ref, revision)
                        .orElseThrow()
                        .discussions()
                        .threads()
                        .getFirst()
                        .anchor())
                .isNull();
        jdbc.update("""
            INSERT INTO pull_request_requested_reviewers(pull_request_id,user_id,requested_at,requested_by_id)
            VALUES (?,?,CAST(? AS timestamptz),?)
            """, stored.getId(), id(merger), merged.minusSeconds(30).toString(), id(reader));
        jdbc.update(
                "UPDATE issue SET closed_at = CAST(? AS timestamptz), closed_by_id = ? WHERE id = ?",
                merged.plusMillis(100).toString(),
                id(merger),
                stored.getId());
        for (var at : List.of(merged.minusSeconds(1), merged)) {
            jdbc.update("""
                INSERT INTO activity_event(id,workspace_id,connection_id,event_key,event_type,occurred_at,
                    actor_id,repository_id,target_type,target_id)
                VALUES (gen_random_uuid(),?,?,?,'PULL_REQUEST_CLOSED',CAST(? AS timestamptz),?,?,'pull_request',?)
                """, space, connection, "close-" + at, at.toString(), id(reader), id(repo), stored.getId());
        }
        long group = requestTeam(workspace, stored, merged);
        requestTeam(other, stored, merged);
        var updated = details.read(item, account, ref, revision).orElseThrow();
        assertThat(updated.work().requestedTeams()).singleElement().satisfies(request -> {
            assertThat(request.id()).isEqualTo(group);
            assertThat(request.requestedAt()).isEqualTo(merged);
            assertThat(Objects.requireNonNull(request.requestedBy()).id()).isEqualTo(id(reader));
        });
        jdbc.update("INSERT INTO workspace_team_settings(workspace_id,team_id,hidden) VALUES (?,?,true)", space, group);
        assertThat(details.read(item, account, ref, revision)
                        .orElseThrow()
                        .work()
                        .requestedTeams())
                .isEmpty();
        assertThat(updated.work().reviewers()).singleElement().satisfies(request -> {
            assertThat(request.requestedAt()).isEqualTo(merged.minusSeconds(30));
            assertThat(Objects.requireNonNull(request.requestedBy()).id()).isEqualTo(id(reader));
        });
        assertThat(updated.history())
                .filteredOn(event -> event.kind().equals("PULL_REQUEST_CLOSED"))
                .extracting(
                        event -> event.actor() == null ? null : event.actor().id())
                .containsExactly(merger.getId().toString(), null);
        if (type == IdentityProviderType.GITLAB) {
            jdbc.update("UPDATE repository SET repository_access='DISABLED' WHERE id=?", id(repo));
            // GitLab gives no revision to a reader without the repository files.
            var withoutFiles = details.read(item, account, ref, null).orElseThrow();
            assertThat(updated.work().checks()).isEqualTo(CheckState.FAILURE);
            assertThat(withoutFiles.work().checks()).isNull();
            assertThat(withoutFiles.checkRuns()).isNull();
            assertThat(withoutFiles.pipelineUrl()).isNull();
            assertThat(withoutFiles.testReport()).isNull();
            assertThat(withoutFiles.headSha()).isNull();
            assertThat(withoutFiles.commitUrl()).isNull();
            assertThat(withoutFiles.history()).allSatisfy(event -> {
                assertThat(event.path()).isNull();
                assertThat(event.line()).isNull();
            });
            assertThat(withoutFiles.commits()).isNull();
            assertThat(withoutFiles.changes()).isNull();
            var kept = Objects.requireNonNull(withoutFiles.merge());
            assertThat(kept.mergeCommitSha()).isNull();
            assertThat(kept.mergedAt()).isEqualTo(merged);
            assertThat(withoutFiles.discussions().threads()).isEmpty();
            jdbc.update("UPDATE repository SET repository_access='ENABLED' WHERE id=?", id(repo));
        }
        assertThatThrownBy(() -> details.read(item, account, ref, "b".repeat(40)))
                .isInstanceOf(EntityNotFoundException.class);
        listed(workspace, repo);
        assertThatThrownBy(() -> details.read(item, account, ref, revision))
                .isInstanceOf(EntityNotFoundException.class);
    }

    private void connect(IdentityProviderType type) {
        provider = type == IdentityProviderType.GITLAB ? ensureGitLabProvider() : ensureGitHubProvider();
        reader = user("reader");
        workspace = createWorkspace("readers", "Readers", "readers", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
    }

    private long requestTeam(Workspace owner, PullRequest pull, Instant requested) {
        long nativeId = nativeIds.incrementAndGet();
        long organization = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO organization(provider_id,native_id,login) VALUES (?,?,?) RETURNING id",
                Long.class,
                pull.getProviderId(),
                nativeId,
                "owner-" + nativeId));
        long source = WorkspaceTestFixtures.sourceId(id(owner));
        WorkspaceTestFixtures.inWorkspace(
                jdbc,
                id(owner),
                bound -> bound.update(
                        "INSERT INTO workspace_organization(workspace_id,connection_id,organization_id) VALUES (?,?,?)",
                        id(owner),
                        source,
                        organization));
        long team = Objects.requireNonNull(
                jdbc.queryForObject("""
                INSERT INTO team(provider_id,native_id,organization_id,name,slug) VALUES (?,?,?,'App','app') RETURNING id
                """, Long.class, pull.getProviderId(), nativeIds.incrementAndGet(), organization));
        jdbc.update("""
                INSERT INTO pull_request_requested_team(pull_request_id,team_id,requested_at,requested_by_id)
                VALUES (?,?,CAST(? AS timestamptz),?)
                """, pull.getId(), team, requested.toString(), id(reader));
        return team;
    }

    private long review(PullRequest pull, String state) {
        return Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO pull_request_review(native_id,provider_id,pull_request_id,author_id,state,is_dismissed,body)
                VALUES (?,?,?,?,?,false,'') RETURNING id
                """, Long.class, nativeIds.incrementAndGet(), pull.getProviderId(), pull.getId(), id(reader), state));
    }

    private User user(String login) {
        return userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), login, provider));
    }

    @Test
    void shouldApplyEachFeatureLevelToTheReaderOfAPublicGitLabProject() {
        connect(IdentityProviderType.GITLAB);
        var project = repository(Repository.Visibility.PUBLIC);
        var source = monitor(workspace, project);
        jdbc.update(
                "UPDATE repository_to_monitor SET repository_visibility_confirmed_at = statement_timestamp(),"
                        + " public_observation_at = statement_timestamp(), " + WorkspaceTestFixtures.WITH_CURRENT_ACCESS
                        + " WHERE workspace_id = ? AND id = ?",
                id(workspace),
                source.getId());
        jdbc.update(
                "UPDATE repository SET issues_access='DISABLED', merge_requests_access='PRIVATE' WHERE id = ?",
                id(project));
        var key = new RepositoryReadAccess.Source(source.getConnectionId(), id(project));
        long account = accountId(reader);
        WorkspaceTestFixtures.completeListing(jdbc, id(project), Duration.ZERO, Map.of());
        assertThat(access.features(id(workspace), account).get(key)).containsExactly(Feature.FILES);
        WorkspaceTestFixtures.completeListing(jdbc, id(project), Duration.ZERO, Map.of(id(reader), Permission.TRIAGE));
        assertThat(access.features(id(workspace), account).get(key))
                .containsExactlyInAnyOrder(Feature.CHANGES, Feature.FILES);
        jdbc.update(
                "UPDATE repository SET repository_access = NULL, merge_requests_access='ENABLED' WHERE id = ?",
                id(project));
        WorkspaceTestFixtures.completeListing(jdbc, id(project), Duration.ZERO, Map.of());
        assertThat(access.features(id(workspace), account).get(key)).containsExactly(Feature.CHANGES);
    }

    private Set<Long> confirmed() {
        return access.confirmedFor(id(workspace), accountId(reader));
    }

    private Repository repository(Repository.Visibility visibility) {
        long nativeId = nativeIds.incrementAndGet();
        Repository repository = new Repository();
        repository.setNativeId(nativeId);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("repository-" + nativeId);
        repository.setNameWithOwner("readers/repository-" + nativeId);
        repository.setHtmlUrl(provider.getServerUrl() + "/readers/repository-" + nativeId);
        repository.setVisibility(visibility);
        repository.setPrivate(visibility != Repository.Visibility.PUBLIC);
        repository.setDefaultBranch("main");
        var saved = repositories.saveAndFlush(repository);
        if (provider.getType() == IdentityProviderType.GITLAB)
            WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, id(saved));
        return saved;
    }

    private RepositoryToMonitor monitor(Workspace target, Repository repository) {
        return monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                target, repository.getNameWithOwner(), repository.getNativeId()));
    }

    /** One sync of {@code target} listed exactly {@code readers}. */
    private void listed(Workspace target, Repository repository, User... readers) {
        record(
                monitors.findOneByWorkspaceIdAndConnectionIdAndNativeId(
                                id(target), WorkspaceTestFixtures.sourceId(id(target)), repository.getNativeId())
                        .orElseThrow(),
                new ReaderListing.Listed(
                        Arrays.stream(readers).map(User::getNativeId).collect(Collectors.toSet())));
    }

    private void record(RepositoryToMonitor monitor, ReaderListing listing) {
        syncTargets.recordRepositoryReaders(
                syncTargets.beginReadersProof(
                        monitor.getWorkspaceId(),
                        monitor.getId(),
                        monitor.getNativeId(),
                        Objects.requireNonNull(provider.getId())),
                listing);
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private static long id(Repository repository) {
        return Objects.requireNonNull(repository.getId());
    }

    private static long id(User user) {
        return Objects.requireNonNull(user.getId());
    }
}
