package de.tum.cit.aet.hephaestus.work.scm.gitlab.sync;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.connections.spi.ProviderReply;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabItemIdentity;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabTokenService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabWebClients;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.workspaces.scm.gitlab.common.GitLabProperties;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

/**
 * The REST reads that prove a GitLab note deletion. GitLab selects the parent of each note read by its number, which it
 * can give to another item. The listing names the parent of each note, and {@link #confirmParent} belongs after the last
 * note read.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabNoteClient {
    /** A page of 100 notes, or one item with a long description, can exceed the default limit of 256 KB. */
    private static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;

    private final GitLabTokenService tokens;
    private final GitLabProperties properties;
    private final GitLabItemIdentity identity;
    private final WebClient client;

    public GitLabNoteClient(
            GitLabTokenService tokens,
            GitLabProperties properties,
            GitLabWebClients builder,
            GitLabItemIdentity identity) {
        this.tokens = tokens;
        this.properties = properties;
        this.identity = identity;
        this.client = builder.builder()
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(MAX_RESPONSE_BYTES))
                .build();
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
            Issue parent,
            GitLabSyncReports.Cancellation cancellation) {
        int iid = parent.getNumber();
        boolean mergeRequest = parent instanceof PullRequest;
        var handle = cancellation.handle();
        long workspaceId = read.connection().workspaceId();
        Set<Long> ids = new HashSet<>();
        Long total = null;
        String token = tokens.getAccessToken(workspaceId);
        String url = tokens.resolveServerUrl(workspaceId)
                + "/api/v4/projects/{project}/"
                + (mergeRequest ? "merge_requests" : "issues")
                + "/{iid}/notes";
        for (int page = 1; page <= GitLabSyncConstants.MAX_PAGINATION_PAGES; page++) {
            if (cancellation.stopsHere() || Thread.currentThread().isInterrupted()) return null;
            var response = client.get()
                    .uri(url + "?per_page=100&page={page}&order_by=created_at&sort=asc", read.nativeId(), iid, page)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .attribute(GitLabGraphQlClientProvider.SCOPE_ID_ATTRIBUTE, workspaceId)
                    .retrieve()
                    .toEntity(new ParameterizedTypeReference<List<Note>>() {})
                    .block(properties.graphqlTimeout());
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
            if (response == null || response.getBody() == null) return null;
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

    /** Whether a direct read of each note returns 404. */
    boolean confirmMissingNotes(
            GitLabProjectAdmission.ProjectRead read,
            String projectPath,
            int iid,
            boolean mergeRequest,
            List<Long> nativeIds,
            GitLabSyncReports.Cancellation cancellation) {
        long workspaceId = read.connection().workspaceId();
        var handle = cancellation.handle();
        String token = tokens.getAccessToken(workspaceId);
        String url = tokens.resolveServerUrl(workspaceId)
                + "/api/v4/projects/{project}/"
                + (mergeRequest ? "merge_requests" : "issues")
                + "/{iid}/notes/{note}";
        for (Long nativeId : nativeIds) {
            if (nativeId == null
                    || nativeId <= 0
                    || cancellation.stopsHere()
                    || Thread.currentThread().isInterrupted()) return false;
            Boolean missing = client.get()
                    .uri(url, read.nativeId(), iid, nativeId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .attribute(GitLabGraphQlClientProvider.SCOPE_ID_ATTRIBUTE, workspaceId)
                    .retrieve()
                    .toBodilessEntity()
                    .map(response -> false)
                    .onErrorResume(
                            WebClientResponseException.class,
                            failure -> Mono.just(
                                    ProviderReply.classify(ProviderReply.signalOf(failure), Instant.now())
                                            instanceof ProviderReply.NotFound))
                    .block(properties.graphqlTimeout());
            if (!Boolean.TRUE.equals(missing)) return false;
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
     * ID to a second item, so the stored ID at the end means that the earlier reads were about this parent too. That
     * holds unless a GitLab replica that is behind answers this read.
     */
    boolean confirmParent(
            GitLabProjectAdmission.ProjectRead read, Issue parent, GitLabSyncReports.Cancellation cancellation) {
        if (cancellation.stopsHere() || Thread.currentThread().isInterrupted()) return false;
        long workspaceId = read.connection().workspaceId();
        boolean mergeRequest = parent instanceof PullRequest;
        Parent current = client.get()
                .uri(
                        tokens.resolveServerUrl(workspaceId)
                                + "/api/v4/projects/{project}/"
                                + (mergeRequest ? "merge_requests" : "issues")
                                + "/{iid}",
                        read.nativeId(),
                        parent.getNumber())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.getAccessToken(workspaceId))
                .attribute(GitLabGraphQlClientProvider.SCOPE_ID_ATTRIBUTE, workspaceId)
                .retrieve()
                .bodyToMono(Parent.class)
                .block(properties.graphqlTimeout());
        if (current == null || current.id() == null) return false;
        return !replaced(read, parent, current.id());
    }

    private boolean replaced(GitLabProjectAdmission.ProjectRead read, Issue parent, long currentId) {
        return identity.refuses(
                parent instanceof PullRequest
                        ? GitLabItemIdentity.Path.MERGE_REQUEST_NOTE_SWEEP
                        : GitLabItemIdentity.Path.ISSUE_NOTE_SWEEP,
                read.repositoryId(),
                parent.getNumber(),
                parent.getNativeId(),
                currentId);
    }
}
