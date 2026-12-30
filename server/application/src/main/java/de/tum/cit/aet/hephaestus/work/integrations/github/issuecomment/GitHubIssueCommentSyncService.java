package de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.DEFAULT_PAGE_SIZE;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Waiter;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads.Coverage;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads.Query;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHIssueComment;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Continues the embedded comments. GitHub exposes a pull request's comments under a different root. */
@Service
@RequiredArgsConstructor
public class GitHubIssueCommentSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubIssueCommentSyncService.class);
    private static final String QUERY_DOCUMENT = "GetIssueComments";
    private static final String PULL_REQUEST_QUERY_DOCUMENT = "GetPullRequestComments";
    private static final String ISSUE_PARENT_PATH = "repository.issue";
    private static final String PULL_REQUEST_PARENT_PATH = "repository.pullRequest";

    private final GitHubIssueCommentProcessor commentProcessor;
    private final RepositoryRepository repositoryRepository;
    private final SourceWrites sourceWrites;
    private final GitHubReads reads;
    private static final int PARENT_REPAIR_CHUNK = 1000;

    /**
     * Moves this repository's comments from issue rows a stored GitHub pull request contradicts to that pull
     * request, from what is already stored and with no provider call. The ceiling is fixed when the pass starts,
     * each chunk commits on its own and starts after the last id the previous one covered; comments stored after
     * the start wait for the next pass.
     *
     * @return the number of comments moved
     */
    public int repairCanonicalParents(long repositoryId) {
        long ceiling = commentProcessor.canonicalParentCeiling(repositoryId);
        long after = 0;
        int moved = 0;
        while (after < ceiling) {
            var chunk = commentProcessor.moveToCanonicalParents(repositoryId, after, ceiling, PARENT_REPAIR_CHUNK);
            moved += chunk.moved();
            if (chunk.lastId() <= after) break;
            after = chunk.lastId();
        }
        if (moved > 0) {
            log.info("Moved comments to their pull request: repositoryId={}, comments={}", repositoryId, moved);
        }
        return moved;
    }

    public SyncResult syncRemainingComments(Long scopeId, PullRequest pull, @Nullable String startCursor) {
        return comments(scopeId, pull, startCursor, null);
    }

    /** Keep the grant of the issue pass. No request may follow a reconnect. */
    public SyncResult syncIssueComments(Grant grant, Issue issue, String startCursor) {
        return comments(grant.connection().workspaceId(), issue, startCursor, grant);
    }

    /** Fetch outside a transaction, then store the pages received before a stop in one fenced write. */
    private SyncResult comments(long scopeId, Issue issue, @Nullable String startCursor, @Nullable Grant issueGrant) {
        if (issue == null || issue.getRepository() == null) {
            log.warn(
                    "Skipped remaining comment sync: reason=issueOrRepositoryNull, issueId={}",
                    issue != null ? issue.getId() : "null");
            return SyncResult.completed(0);
        }

        // A caller can carry the issue across page transactions. Its repository can be a proxy of the old session, so
        // the name comes from the stored repository, and the write builds its context from it again.
        Long repositoryId = Objects.requireNonNull(issue.getRepository().getId());
        String nameWithOwner = repositoryRepository
                .findByIdWithOrganization(repositoryId)
                .orElseThrow(() -> new IllegalStateException("Repository no longer exists during comment sync"))
                .getNameWithOwner();
        String safeNameWithOwner = sanitizeForLog(nameWithOwner);
        Optional<RepositoryOwnerAndName> parsedName = GitHubRepositoryNameParser.parse(nameWithOwner);
        if (parsedName.isEmpty()) {
            log.warn("Skipped remaining comment sync: reason=invalidRepoNameFormat, repoName={}", safeNameWithOwner);
            return SyncResult.completed(0);
        }
        RepositoryOwnerAndName ownerAndName = parsedName.get();

        var grant = issueGrant == null ? reads.begin(scopeId) : issueGrant;
        String document = issueGrant == null ? PULL_REQUEST_QUERY_DOCUMENT : QUERY_DOCUMENT;
        String parent = issueGrant == null ? PULL_REQUEST_PARENT_PATH : ISSUE_PARENT_PATH;
        var text = new HashMap<>(Map.of("owner", ownerAndName.owner(), "name", ownerAndName.name()));
        if (startCursor != null) text.put("after", startCursor);
        var args =
                new Arguments(Map.copyOf(text), Map.of("number", issue.getNumber()), new Page(DEFAULT_PAGE_SIZE, true));
        var result = reads.collect(
                grant,
                new Query<>(document, Waiter.SYNC, parent + ".comments", GHIssueComment.class),
                args,
                Coverage.KEEP_PARTIAL,
                null,
                (node, head) -> new FetchedComment(
                        node,
                        issueGrant == null
                                ? new CommentRead(head, true, grant.connection().connectionId())
                                : CommentRead.UNCONFIRMED));
        int totalSynced = result.nodes().isEmpty()
                ? 0
                : sourceWrites.write(
                        result.grant(), () -> storeComments(result.nodes(), repositoryId, issue.getNumber(), scopeId));
        var refusal = result.refusal();
        if (refusal != null) throw new InstallationRefusedException(refusal.installationId(), null);
        log.debug(
                "Completed remaining comment sync: repoName={}, issueNumber={}, additionalComments={}",
                safeNameWithOwner,
                issue.getNumber(),
                totalSynced);
        return SyncResult.ofListRead(!result.complete(), result.rateLimited(), totalSynced);
    }

    private record FetchedComment(GHIssueComment node, CommentRead read) {}

    /** Stores the comments GitHub returned for one issue or pull request; the caller runs it in one transaction. */
    private int storeComments(List<FetchedComment> comments, Long repositoryId, int issueNumber, Long scopeId) {
        Repository repository = repositoryRepository
                .findByIdWithOrganization(repositoryId)
                .orElseThrow(() -> new IllegalStateException("Repository no longer exists during comment sync"));
        ProcessingContext context = ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITHUB);
        int stored = 0;
        for (var comment : comments) {
            GitHubCommentDTO dto = GitHubCommentDTO.fromIssueComment(comment.node());
            if (dto != null && commentProcessor.process(dto, issueNumber, context, comment.read()) != null) {
                stored++;
            }
        }
        return stored;
    }
}
