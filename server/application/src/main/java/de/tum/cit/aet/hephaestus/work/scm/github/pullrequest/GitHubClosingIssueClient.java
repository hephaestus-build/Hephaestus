package de.tum.cit.aet.hephaestus.work.scm.github.pullrequest;

import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Timeout;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Waiter;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.scm.github.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.work.scm.github.common.listing.GitHubReads.Coverage;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequest;
import java.util.ArrayList;
import java.util.Map;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** Reads the closing references beyond a pull request's embedded first page. */
@Service
@RequiredArgsConstructor
public class GitHubClosingIssueClient {

    private static final String FIELD = "node.closingIssuesReferences";
    private final GitHubReads reads;

    /** The outer pull page owns a retry when GitHub could not return the reference field. */
    static final class UnreadableReferences extends IllegalStateException {
        final ClassificationResult failure;

        UnreadableReferences(ClassificationResult failure) {
            super("GitHub could not return the closing references");
            this.failure = failure;
        }
    }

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

        String cursor = info.getEndCursor();
        if (cursor == null || cursor.isBlank()) throw new IllegalStateException("Missing closing reference cursor");
        var args = new Arguments(Map.of("id", pull.getId(), "after", cursor), Map.of(), null, Timeout.EXTENDED);
        var result = reads.collect(
                source.get(),
                "GetPullRequestClosingIssues",
                args,
                waiter,
                FIELD,
                GHIssue.class,
                Coverage.REQUIRE_COMPLETE,
                null);
        if (result.missingField() != null) throw new UnreadableReferences(result.missingField());
        if (!result.complete())
            throw new IllegalStateException("Closing issue reference pagination stopped before the end");
        var issues = new ArrayList<>(first.getNodes());
        issues.addAll(result.nodes());
        first.setNodes(issues);
        info.setHasNextPage(false);
    }
}
