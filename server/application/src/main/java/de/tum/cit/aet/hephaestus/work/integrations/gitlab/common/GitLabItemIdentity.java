package de.tum.cit.aet.hephaestus.work.integrations.gitlab.common;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.metrics.GitLabMetrics;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Keeps one GitLab item out of the row of another. GitLab lets an admin create an issue at the number of a deleted one
 * (<a href="https://docs.gitlab.com/api/issues/#create-an-issue">create an issue</a>), and the mirror still holds the
 * row of the deleted item, tombstoned or still live. Its feedback, events and references belong to the deleted item,
 * so only a sync can give the number of a deleted item to a new row. Each refusal names the repository, the
 * number and both native IDs, and counts on {@value GitLabMetrics#SCM_ITEM_IDENTITY_REFUSALS} by the path that refused.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabItemIdentity {

    private static final Logger log = LoggerFactory.getLogger(GitLabItemIdentity.class);

    /**
     * Only a public sync can replace a locked tombstone. A late read of an earlier owner of the number must
     * never displace its successor, even if the successor has since been deleted too.
     */
    public static boolean retireIfReplaced(IssueRepository issues, Issue locked, long providerId, long incomingId) {
        if (locked.getNativeId() == incomingId || locked.getDeletedAt() == null || locked.isHiddenAsConfidential()) {
            return false;
        }
        String type = locked instanceof PullRequest ? "PULL_REQUEST" : "ISSUE";
        var original = issues.findHolding(providerId, locked.getNativeId(), type);
        if (original.isEmpty() || original.get().getId() != locked.getId()) return false;
        if (issues.findHolding(providerId, incomingId, type).isPresent()) return false;

        locked.retire();
        // Release the number before a user or label write can clear the persistence context.
        issues.flush();
        return true;
    }

    /** A stored note can only be changed through its own parent. Entity equality checks the table and row ID. */
    public static boolean refusesNote(long noteId, @Nullable Issue parent, @Nullable Issue storedParent) {
        if (storedParent == null) {
            log.warn("Skipped GitLab note: reason=missingParent, noteId={}", noteId);
            return true;
        }
        if (Objects.equals(parent, storedParent)) return false;
        log.warn("Skipped GitLab note: reason=belongsToAnotherParent, noteId={}", noteId);
        return true;
    }

    /** Where an item was refused: the closed values of the {@code path} tag. */
    public enum Path {
        ISSUE_WEBHOOK("ISSUE"),
        ISSUE_SYNC("ISSUE"),
        MERGE_REQUEST_WEBHOOK("MERGE_REQUEST"),
        MERGE_REQUEST_SYNC("MERGE_REQUEST"),
        CONFIDENTIAL_HOOK("ISSUE"),
        ISSUE_NOTE_SWEEP("ISSUE"),
        MERGE_REQUEST_NOTE_SWEEP("MERGE_REQUEST");

        private final String type;

        Path(String type) {
            this.type = type;
        }

        String tag() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private final Map<Path, Counter> refusals = new EnumMap<>(Path.class);

    public GitLabItemIdentity(MeterRegistry meters) {
        // Every series exists from the start, so the first refusal shows as an increase.
        for (Path path : Path.values()) {
            refusals.put(
                    path,
                    Counter.builder(GitLabMetrics.SCM_ITEM_IDENTITY_REFUSALS)
                            .description("GitLab writes and note deletions refused because the row at the number holds"
                                    + " another item")
                            .tag("provider", "gitlab")
                            .tag("path", path.tag())
                            .register(meters));
        }
    }

    /**
     * Whether the row at {@code iid} holds another item than the one read. A refusal is logged and counted here, so
     * the caller only stops.
     */
    public boolean refuses(Path path, long repositoryId, int iid, long storedNativeId, long incomingNativeId) {
        if (storedNativeId == incomingNativeId) {
            return false;
        }
        log.warn(
                "GitLab item number held by another item: repositoryId={}, type={}, iid={}, storedNativeId={},"
                        + " incomingNativeId={}",
                repositoryId,
                path.type,
                iid,
                storedNativeId,
                incomingNativeId);
        Objects.requireNonNull(refusals.get(path)).increment();
        return true;
    }
}
