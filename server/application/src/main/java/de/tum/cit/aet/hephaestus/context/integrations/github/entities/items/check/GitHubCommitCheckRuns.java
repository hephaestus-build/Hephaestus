package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier.rethrowIfStopped;
import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubApp;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHApp;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHCheckConclusionState;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHCheckRun;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHCheckStatusState;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHCheckSuite;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHCheckSuiteConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHStatusCheckRollup;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHStatusCheckRollupContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHStatusContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHStatusState;
import de.tum.cit.aet.hephaestus.platform.security.EncryptionException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientException;
import org.springframework.stereotype.Component;

/**
 * Reads the check runs and commit statuses of one commit from GitHub. Best effort: a failed read is logged and
 * records nothing, so the stored runs stay as the last read left them.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class GitHubCommitCheckRuns {

    private static final String QUERY_DOCUMENT = "GetCommitCheckRuns";

    private final GitHubGraphQlClientProvider clients;
    private final GitHubSyncProperties syncProperties;
    private final GitHubApp app;
    private final SourceWrites sourceWrites;

    /**
     * Gives the runs to {@code store}, in one transaction that holds the connection that the read used. A read that gives
     * nothing stores nothing. A failure of {@code store} reaches the caller.
     *
     * @throws ConnectionEndedException when the connection ended during the read; nothing is stored
     */
    public void read(long scopeId, String nameWithOwner, String sha, Consumer<HeadCheckRuns> store) {
        read(scopeId, nameWithOwner, sha, store, false);
    }

    /** A hook can leave a snapshot for later. The scheduled read must stop with the rest of its installation. */
    void read(long scopeId, String nameWithOwner, String sha, Consumer<HeadCheckRuns> store, boolean sync) {
        SourceGrant grant = sourceWrites.find(scopeId, IntegrationKind.GITHUB).orElse(null);
        if (grant == null) {
            log.info(
                    "Check runs not read: repoName={}, sha={}, reason=noActiveConnection",
                    sanitizeForLog(nameWithOwner),
                    sha);
            return;
        }
        HeadCheckRuns runs = fetch(grant, nameWithOwner, sha, sync).orElse(null);
        if (runs == null) return;
        sourceWrites.write(grant, () -> {
            store.accept(runs);
            return runs;
        });
    }

    private Optional<HeadCheckRuns> fetch(SourceGrant grant, String nameWithOwner, String sha, boolean sync) {
        var name = GitHubRepositoryNameParser.parse(nameWithOwner).orElse(null);
        if (name == null) return Optional.empty();
        try {
            Instant observedAt = Instant.now();
            ClientGraphQlResponse response = page(grant, name, sha, null);
            if (response == null || !response.isValid() || !response.getErrors().isEmpty()) {
                log.warn("Check run read got no whole answer: repoName={}, sha={}", sanitizeForLog(nameWithOwner), sha);
                return Optional.empty();
            }
            if (!sha.equals(response.field("repository.object.oid").getValue())) return Optional.empty();
            GHStatusCheckRollup rollup =
                    response.field("repository.object.statusCheckRollup").toEntity(GHStatusCheckRollup.class);
            GHCheckSuiteConnection suites =
                    response.field("repository.object.checkSuites").toEntity(GHCheckSuiteConnection.class);
            if (rollup != null) readOn(grant, name, sha, rollup);
            var runs = toRuns(sha, rollup, suites, app.appId(), observedAt);
            if (runs.isEmpty())
                log.info(
                        "Check runs not stored: repoName={}, sha={}, reason=noRollup",
                        sanitizeForLog(nameWithOwner),
                        sha);
            return runs;
        } catch (GraphQlClientException
                | ProviderReply.ThrottleException
                | InstallationNotFoundException
                | InstallationRefusedException
                | CredentialUnreadableException
                | EncryptionException
                | UncheckedIOException
                | IllegalStateException e) {
            if (sync) rethrowIfStopped(e);
            log.warn(
                    "Check run read failed: repoName={}, sha={}, error={}",
                    sanitizeForLog(nameWithOwner),
                    sha,
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private @Nullable ClientGraphQlResponse page(
            SourceGrant grant, RepositoryOwnerAndName name, String sha, @Nullable String after) {
        var request = clients.forConnection(grant.workspaceId(), grant.connection(), syncProperties.graphqlTimeout())
                .documentName(QUERY_DOCUMENT)
                .variable("owner", name.owner())
                .variable("name", name.name())
                .variable("oid", sha);
        return ScmGraphQlRead.execute(after == null ? request : request.variable("after", after));
    }

    /** Adds the later pages to the first. If one cannot be read, the last page still says that more follow. */
    private void readOn(SourceGrant grant, RepositoryOwnerAndName name, String sha, GHStatusCheckRollup rollup) {
        var contexts = rollup.getContexts();
        if (contexts == null || contexts.getNodes() == null) return;
        var nodes = new ArrayList<>(contexts.getNodes());
        var seen = new HashSet<String>();
        while (!whole(contexts.getPageInfo()) && nodes.size() < HeadCheckRuns.MAX_RUNS) {
            String after = contexts.getPageInfo() == null
                    ? null
                    : contexts.getPageInfo().getEndCursor();
            if (after == null || after.isBlank() || !seen.add(after)) break;
            var response = page(grant, name, sha, after);
            if (response == null
                    || !response.isValid()
                    || !response.getErrors().isEmpty()
                    || !sha.equals(response.field("repository.object.oid").getValue())) break;
            var next = response.field("repository.object.statusCheckRollup").toEntity(GHStatusCheckRollup.class);
            if (next == null || next.getState() != rollup.getState() || next.getContexts() == null) break;
            var page = next.getContexts().getNodes();
            if (page == null || page.isEmpty()) break;
            nodes.addAll(page);
            contexts.setPageInfo(next.getContexts().getPageInfo());
        }
        contexts.setNodes(nodes);
    }

    /**
     * The runs the rollup lists. A read only follows a suite or status that ended, so a missing rollup or list says
     * the read lagged, not that the commit has no runs, and gives nothing.
     *
     * <p>The list is complete only when nothing GitHub knows of is still to come: every page was read, the rollup waits
     * for no expected status, every listed run has ended, and every check suite with runs has completed. A failed
     * rollup is no such sign: GitHub reports a failure while other runs still go, and a suite still under way can add
     * a run that waits for another. A suite that waits for approval of its workflows makes the list incomplete,
     * whatever the rollup says. A CI that has posted nothing yet cannot be seen at all. A pending rollup shows in
     * the listed runs and suites, so they decide, without the runs and suite of Hephaestus's own app
     * ({@code ownAppId}): its run follows the review and is no evidence about the work.
     */
    static Optional<HeadCheckRuns> toRuns(
            String sha,
            @Nullable GHStatusCheckRollup rollup,
            @Nullable GHCheckSuiteConnection suites,
            long ownAppId,
            Instant observedAt) {
        var contexts = rollup == null ? null : rollup.getContexts();
        if (rollup == null || contexts == null) return Optional.empty();
        List<HeadCheckRuns.Run> runs = new ArrayList<>();
        // An overlapping page can hide an omitted run. Do not publish a completion from it.
        var ids = new HashSet<String>();
        boolean identified = contexts.getNodes() != null;
        for (GHStatusCheckRollupContext context :
                Objects.requireNonNullElse(contexts.getNodes(), List.<GHStatusCheckRollupContext>of())) {
            if (context instanceof GHCheckRun run) {
                if (!validId(run.getId()) || !ids.add(run.getId())) {
                    identified = false;
                    continue;
                }
                if (!ownApp(
                        run.getCheckSuite() == null ? null : run.getCheckSuite().getApp(), ownAppId))
                    runs.add(checkRun(run));
            } else if (context instanceof GHStatusContext status
                    && validId(status.getId())
                    && ids.add(status.getId())) {
                runs.add(commitStatus(status));
            } else {
                identified = false;
            }
        }
        boolean complete = identified
                && whole(contexts.getPageInfo())
                && rollup.getState() != null
                && rollup.getState() != GHStatusState.EXPECTED
                && runs.stream().allMatch(HeadCheckRuns.Run::finished)
                && suitesSettled(suites, ownAppId);
        return Optional.of(new HeadCheckRuns(
                sha,
                runs,
                complete,
                observedAt,
                awaitingApproval(suites, ownAppId) ? HeadCheckRuns.AWAITING_APPROVAL : null));
    }

    /**
     * Whether every check suite of the commit that has runs has completed. A suite without runs is left aside: an app
     * that never posts a run leaves its suite queued for ever.
     */
    private static boolean suitesSettled(@Nullable GHCheckSuiteConnection suites, long ownAppId) {
        if (suites == null || suites.getNodes() == null || !whole(suites.getPageInfo())) return false;
        for (var suite : suites.getNodes()) {
            if (suite == null || suite.getCheckRuns() == null || suite.getStatus() == null) return false;
            if (!ownApp(suite.getApp(), ownAppId)
                    && suite.getStatus() != GHCheckStatusState.COMPLETED
                    && suite.getCheckRuns().getTotalCount() != 0) return false;
        }
        return true;
    }

    /**
     * Whether a check suite waits for a maintainer to approve its workflows. GitHub then completes the suite as
     * {@code ACTION_REQUIRED} with no runs, and the rollup can still read success: the CI has not run at all.
     */
    private static boolean awaitingApproval(@Nullable GHCheckSuiteConnection suites, long ownAppId) {
        return suites != null
                && Objects.requireNonNullElse(suites.getNodes(), List.<GHCheckSuite>of()).stream()
                        .anyMatch(suite -> suite != null
                                && !ownApp(suite.getApp(), ownAppId)
                                && suite.getConclusion() == GHCheckConclusionState.ACTION_REQUIRED
                                && suite.getCheckRuns() != null
                                && suite.getCheckRuns().getTotalCount() == 0);
    }

    /** Whether {@code app} is Hephaestus's own GitHub App; without a configured app id, none is. */
    private static boolean ownApp(@Nullable GHApp app, long ownAppId) {
        return ownAppId > 0 && app != null && app.getDatabaseId() != null && app.getDatabaseId() == ownAppId;
    }

    private static boolean whole(@Nullable GHPageInfo page) {
        return page != null && !page.getHasNextPage();
    }

    private static boolean validId(@Nullable String id) {
        return id != null && !id.isBlank() && id.length() <= 256 && id.chars().noneMatch(Character::isISOControl);
    }

    private static HeadCheckRuns.Run checkRun(GHCheckRun run) {
        boolean finished = run.getStatus() == GHCheckStatusState.COMPLETED && run.getConclusion() != null;
        Enum<?> word = finished && run.getConclusion() != null ? run.getConclusion() : run.getStatus();
        var suite = run.getCheckSuite();
        var app = suite == null ? null : suite.getApp();
        String group = app == null ? null : app.getName();
        return new HeadCheckRuns.Run(
                run.getName(),
                group,
                lower(word),
                finished,
                text(run.getDetailsUrl()),
                instant(run.getStartedAt()),
                instant(run.getCompletedAt()),
                new HeadCheckRuns.Occurrence(
                        HeadCheckRuns.Kind.CHECK_RUN,
                        run.getId(),
                        app == null || app.getDatabaseId() == null
                                ? null
                                : app.getDatabaseId().longValue(),
                        lower(run.getStatus()),
                        run.getConclusion() == null ? null : lower(run.getConclusion())));
    }

    /** A commit status keeps only its latest state, so its one time is when it reported that state. */
    private static HeadCheckRuns.Run commitStatus(GHStatusContext status) {
        GHStatusState state = status.getState();
        boolean finished =
                state == GHStatusState.SUCCESS || state == GHStatusState.FAILURE || state == GHStatusState.ERROR;
        Instant reportedAt = instant(status.getCreatedAt());
        return new HeadCheckRuns.Run(
                status.getContext(),
                null,
                lower(state),
                finished,
                text(status.getTargetUrl()),
                finished ? null : reportedAt,
                finished ? reportedAt : null,
                new HeadCheckRuns.Occurrence(
                        HeadCheckRuns.Kind.COMMIT_STATUS, status.getId(), null, lower(state), null));
    }

    private static String lower(@Nullable Enum<?> value) {
        return value == null ? "unknown" : value.name().toLowerCase(Locale.ROOT);
    }

    private static @Nullable String text(@Nullable URI uri) {
        return uri == null ? null : uri.toString();
    }

    private static @Nullable Instant instant(@Nullable OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }
}
