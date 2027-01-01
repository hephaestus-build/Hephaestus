package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWork;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * The REST reads that prove a GitLab note deletion. GitLab selects the parent of each note read by its number, which it
 * can give to another item. The listing names the parent of each note, and {@link #confirmParent} belongs after the last
 * note read.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabNoteClient {
    private final GitLabCalls gitlab;
    private final GitLabSyncProperties properties;
    private final GitLabItemIdentity identity;

    public GitLabNoteClient(GitLabCalls gitlab, GitLabSyncProperties properties, GitLabItemIdentity identity) {
        this.gitlab = gitlab;
        this.properties = properties;
        this.identity = identity;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Note(
            long id, @JsonProperty("noteable_id") @Nullable Long parentId) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Parent(@Nullable Long id) {}

    /** @return every note ID, or {@code null} when the listing is not provably complete or names another parent */
    @Nullable
    Set<Long> listNotes(
            GitLabProjectAdmission.ProjectRead read,
            String projectPath,
            GitLabWork parent,
            GitLabSyncReports.Cancellation cancellation) {
        int iid = parent.getIid();
        boolean mergeRequest = parent instanceof MergeRequest;
        var handle = cancellation.handle();
        long workspaceId = read.connection().workspaceId();
        Set<Long> ids = new HashSet<>();
        Long total = null;
        var access = gitlab.ofWorkspace(workspaceId, read.connection().fencingToken());
        String notes = parent(mergeRequest) + "/notes?per_page=100&page={page}&order_by=created_at&sort=asc";
        for (int page = 1; page <= GitLabSyncConstants.MAX_PAGINATION_PAGES; page++) {
            if (cancellation.stopsHere() || Thread.currentThread().isInterrupted()) return null;
            var response = access.read(
                    properties.graphqlTimeout(),
                    new ParameterizedTypeReference<List<Note>>() {},
                    notes,
                    read.nativeId(),
                    iid,
                    page);
            if (handle != null) {
                handle.progress(
                        null,
                        null,
                        SyncProgress.ofResource(
                                SyncPhase.SWEEP,
                                "Checking notes on "
                                        + projectPath
                                        + (mergeRequest ? "!" : "#")
                                        + iid
                                        + ", page "
                                        + page,
                                projectPath,
                                null,
                                null));
            }
            if (response.getBody() == null) return null;
            HttpHeaders headers = response.getHeaders();
            String next = headers.getFirst("X-Next-Page");
            String count = headers.getFirst("X-Total");
            String current = headers.getFirst("X-Page");
            if (next == null || count == null || current == null || Integer.parseInt(current) != page) return null;
            long observedTotal = Long.parseLong(count);
            if (observedTotal < 0 || (total != null && total != observedTotal)) return null;
            total = observedTotal;
            for (Note note : response.getBody()) {
                if (note.id() <= 0 || !ids.add(note.id())) return null;
                if (note.parentId() == null || replaced(read, parent, note.parentId())) return null;
            }
            if (next.isBlank()) return ids.size() == total ? ids : null;
            if (Integer.parseInt(next) != page + 1 || response.getBody().isEmpty()) return null;
        }
        return null;
    }

    /** Whether a direct read of each note returns 404. An outage of GitLab goes on to the caller. */
    boolean confirmMissingNotes(
            GitLabProjectAdmission.ProjectRead read,
            String projectPath,
            int iid,
            boolean mergeRequest,
            List<Long> nativeIds,
            GitLabSyncReports.Cancellation cancellation) {
        long workspaceId = read.connection().workspaceId();
        var handle = cancellation.handle();
        var access = gitlab.ofWorkspace(workspaceId, read.connection().fencingToken());
        for (Long nativeId : nativeIds) {
            if (nativeId == null
                    || nativeId <= 0
                    || cancellation.stopsHere()
                    || Thread.currentThread().isInterrupted()) return false;
            try {
                access.read(
                        properties.graphqlTimeout(),
                        Void.class,
                        parent(mergeRequest) + "/notes/{note}",
                        read.nativeId(),
                        iid,
                        nativeId);
                return false;
            } catch (WebClientResponseException refusal) {
                if (TransientFailures.isTransient(refusal)) throw refusal;
                if (!(ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now())
                        instanceof ProviderReply.NotFound)) return false;
            }
            if (handle != null)
                handle.progress(
                        null,
                        null,
                        SyncProgress.ofResource(
                                SyncPhase.SWEEP,
                                "Confirming missing notes on " + projectPath + (mergeRequest ? "!" : "#") + iid,
                                projectPath,
                                null,
                                null));
        }
        return true;
    }

    /**
     * Whether the number still holds the stored parent. Call it after the last note read: GitLab does not give a native
     * ID to a second item, so the stored ID at the end means that the earlier reads were about this parent too, unless
     * a GitLab replica that is behind answers this read.
     */
    boolean confirmParent(
            GitLabProjectAdmission.ProjectRead read, GitLabWork parent, GitLabSyncReports.Cancellation cancellation) {
        if (cancellation.stopsHere() || Thread.currentThread().isInterrupted()) return false;
        Parent current = gitlab.ofWorkspace(
                        read.connection().workspaceId(), read.connection().fencingToken())
                .read(
                        properties.graphqlTimeout(),
                        Parent.class,
                        parent(parent instanceof MergeRequest),
                        read.nativeId(),
                        parent.getIid())
                .getBody();
        if (current == null || current.id() == null) return false;
        return !replaced(read, parent, current.id());
    }

    private static String parent(boolean mergeRequest) {
        return "/projects/{project}/" + (mergeRequest ? "merge_requests" : "issues") + "/{iid}";
    }

    private boolean replaced(GitLabProjectAdmission.ProjectRead read, GitLabWork parent, long currentId) {
        return identity.refuses(
                parent instanceof MergeRequest
                        ? GitLabItemIdentity.Path.MERGE_REQUEST_NOTE_SWEEP
                        : GitLabItemIdentity.Path.ISSUE_NOTE_SWEEP,
                read.repositoryId(),
                parent.getIid(),
                parent.getNativeId(),
                currentId);
    }
}
