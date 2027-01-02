package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import de.tum.cit.aet.hephaestus.context.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Incomplete;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Whole;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Timeout;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Waiter;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads.ListQuery;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequest;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** Reads the closing references beyond a pull request's embedded first page. */
@Service
@RequiredArgsConstructor
public class GitHubClosingIssueClient {

    private static final ListQuery<GHIssue> REFERENCES =
            ListQuery.nodes("GetPullRequestClosingIssues", "node.closingIssuesReferences", GHIssue.class);

    private final GitHubReads reads;

    /** The reader has repeated the request already, so the page loop only settles how the sync ends. */
    static final class UnreadableReferences extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        final Stop stop;

        UnreadableReferences(Stop stop) {
            super("GitHub did not return all closing references: " + stop);
            this.stop = stop;
        }
    }

    public void completeReferences(Long scopeId, @Nullable GHPullRequest pull) {
        completeReferences(() -> reads.begin(scopeId), Waiter.SYNC, pull);
    }

    /** A null entry leaves the stored links unchanged. Only a complete list can replace them. */
    void completeReferences(Supplier<Grant> source, Waiter waiter, @Nullable GHPullRequest pull) {
        if (pull == null || pull.getClosingIssuesReferences() == null) return;
        var first = pull.getClosingIssuesReferences();
        var info = first.getPageInfo();
        if (first.getNodes() == null || info == null) throw new IllegalStateException("Incomplete closing references");
        if (first.getNodes().stream().anyMatch(Objects::isNull) || !info.getHasNextPage()) return;

        var args = new Arguments(Map.of("id", pull.getId()), Map.of(), null, Timeout.EXTENDED);
        switch (reads.rest(source.get(), REFERENCES.waitedForBy(waiter), args, first.getNodes(), true, info)) {
            case Whole<GHIssue>(var issues) -> {
                first.setNodes(issues);
                info.setHasNextPage(false);
            }
            case Incomplete<GHIssue>(var _, var stop) -> {
                if (stop != Stop.HIDDEN_ENTRY) throw new UnreadableReferences(stop);
            }
        }
    }
}
