package de.tum.cit.aet.hephaestus.work.scm.github.pullrequest;

import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;

import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Timeout;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Waiter;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator.GraphQlClassificationContext;
import de.tum.cit.aet.hephaestus.work.scm.github.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssueConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** Reads the closing references beyond a pull request's embedded first page. */
@Slf4j
@Service
@RequiredArgsConstructor
public class GitHubClosingIssueClient {

    private static final String FIELD = "node.closingIssuesReferences";
    private final GitHubReads reads;
    private final GitHubGraphQlSyncCoordinator coordinator;

    public void completeReferences(Long scopeId, @Nullable GHPullRequest pull) {
        completeReferences(() -> reads.begin(scopeId), Waiter.SYNC, pull);
    }

    /** Keep the embedded page unchanged until all later pages have arrived. */
    void completeReferences(Supplier<Grant> source, Waiter waiter, @Nullable GHPullRequest pull) {
        if (pull == null || pull.getClosingIssuesReferences() == null) return;
        var first = pull.getClosingIssuesReferences();
        var info = first.getPageInfo();
        if (first.getNodes() == null || info == null) throw new IllegalStateException("Incomplete closing references");
        if (!info.getHasNextPage()) return;

        var grant = source.get();
        var issues = new ArrayList<>(first.getNodes());
        var cursors = new HashSet<String>();
        String cursor = info.getEndCursor();
        int retries = 0;
        for (int page = 1; page < MAX_PAGINATION_PAGES; page++) {
            if (cursor == null || cursor.isBlank() || Thread.currentThread().isInterrupted()) break;
            var args = new Arguments(Map.of("id", pull.getId(), "after", cursor), Map.of(), null, Timeout.EXTENDED);
            var result = reads.read(
                    grant, "GetPullRequestClosingIssues", args, waiter, FIELD, GHIssueConnection.class, FIELD);
            var failure = result.failure();
            if (failure != null) {
                int limit = failure.category() == Category.RETRYABLE ? 3 : 0;
                var context = new GraphQlClassificationContext(
                        failure, retries++, limit, "closing references", "number", pull.getNumber(), log);
                if (coordinator.handleGraphQlClassification(context)) continue;
                break;
            }
            var next = result.value();
            if (next == null || next.getNodes() == null || next.getPageInfo() == null) break;
            issues.addAll(next.getNodes());
            if (!next.getPageInfo().getHasNextPage()) {
                first.setNodes(issues);
                info.setHasNextPage(false);
                return;
            }
            retries = 0;
            cursors.add(cursor);
            cursor = next.getPageInfo().getEndCursor();
            if (cursors.contains(cursor)) break;
        }
        throw new IllegalStateException("Closing issue reference pagination stopped before the end");
    }
}
