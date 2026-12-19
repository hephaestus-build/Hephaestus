package de.tum.cit.aet.hephaestus.integration.scm.gitlab.feedback;

import static de.tum.cit.aet.hephaestus.integration.scm.gitlab.feedback.GitLabMrResolver.GRAPHQL_TIMEOUT;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.CopyReadRequest;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.CopyReadback;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.FeedbackCopyReader;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.integration.scm.feedback.ScmFeedbackFormatter;
import de.tum.cit.aet.hephaestus.integration.scm.feedback.ScmFeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabTokenService;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabWebClients;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.feedback.GitLabMrResolver.MrCoordinates;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import java.io.Serial;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabFeedbackCopyReader implements FeedbackCopyReader {
    private static final JsonMapper PROVIDER_JSON = new JsonMapper();
    private static final int PAGE_SIZE = 100;
    static final int MAX_PAGES = 3;

    /** The notes whose positions are read at the same time. */
    static final int CONCURRENT_POSITION_READS = 8;

    private final GitLabGraphQlClientProvider provider;
    private final ScmFeedbackTargetResolver targets;
    private final GitLabTokenService tokens;
    private final WebClient rest;
    private final ObjectMapper mapper;

    public GitLabFeedbackCopyReader(
            GitLabGraphQlClientProvider provider,
            ScmFeedbackTargetResolver targets,
            GitLabTokenService tokens,
            GitLabWebClients rest,
            ObjectMapper mapper) {
        this.provider = provider;
        this.targets = targets;
        this.tokens = tokens;
        this.rest = rest.builder().build();
        this.mapper = mapper;
    }

    // Copies already posted on an issue still need their reader for edit, retract and erasure (ADR 0160 d5).
    private static boolean isIssueSubject(String subjectExternalId) {
        return subjectExternalId.lastIndexOf('#') > subjectExternalId.lastIndexOf('!');
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public List<CopyReadback> read(FeedbackTarget target, List<CopyReadRequest> copies) {
        if (copies.isEmpty()) return List.of();
        if (copies.size() > 31) throw new IllegalArgumentException("A package has at most 31 copies");
        var found = new HashMap<Long, JsonNode>();
        try {
            long workspace = target.item().workspaceId();
            if (provider.isRateLimitCritical(workspace))
                throw new UnreadableCopyException("The GitLab rate limit is nearly spent");
            String subject = targets.subject(target, kind());
            boolean issue = isIssueSubject(subject);
            var item = issue
                    ? GitLabMrResolver.parseIssueSubjectExternalId(subject)
                    : GitLabMrResolver.parseSubjectExternalId(subject);
            var requested = copies.stream()
                    .map(copy -> GitLabSyncConstants.extractNumericId(copy.externalRef()))
                    .toList();
            String cursor = null;
            boolean complete = false;
            String author = null;
            for (int page = 0; page < MAX_PAGES; page++) {
                var response = provider.forScope(workspace)
                        .documentName("GetOwnedFeedbackCopies")
                        .variable("fullPath", item.projectPath())
                        .variable("iid", String.valueOf(item.iid()))
                        .variable("last", PAGE_SIZE)
                        .variable("before", cursor)
                        .variable("issue", issue)
                        .execute()
                        .block(GRAPHQL_TIMEOUT);
                if (response == null || !response.getErrors().isEmpty())
                    throw new UnreadableCopyException("GitLab did not answer the notes query");
                String viewer = response.field("currentUser.id").getValue();
                if (viewer == null || viewer.isBlank() || (author != null && !author.equals(viewer)))
                    throw new UnreadableCopyException("GitLab did not name one reading account");
                author = viewer;
                Object payload = response.field(issue ? "project.issue.notes" : "project.mergeRequest.notes")
                        .getValue();
                JsonNode notes = PROVIDER_JSON.valueToTree(payload);
                if (!notes.path("nodes").isArray()
                        || !notes.path("pageInfo").path("hasPreviousPage").isBoolean())
                    throw new UnreadableCopyException("GitLab answered without notes");
                for (var note : notes.path("nodes")) {
                    String id = text(note, "id");
                    if (id == null) throw new UnreadableCopyException("A GitLab note has no identity");
                    long numeric = GitLabSyncConstants.extractNumericId(id);
                    if (requested.contains(numeric) && found.put(numeric, note) != null)
                        throw new UnreadableCopyException("GitLab answered with one note twice");
                }
                complete = !notes.path("pageInfo").path("hasPreviousPage").asBoolean();
                if (complete || found.keySet().containsAll(requested)) break;
                String previous = text(notes.path("pageInfo"), "startCursor");
                if (previous == null || previous.equals(cursor))
                    throw new UnreadableCopyException("The GitLab notes pages do not advance");
                cursor = previous;
            }
            if (author == null) throw new UnreadableCopyException("GitLab did not name one reading account");
            String verifiedAuthor = author;
            boolean fullyRead = complete;
            var positioned = issue ? Map.<Long, JsonNode>of() : positioned(target, item, found);
            return copies.stream()
                    .map(copy -> read(
                            target,
                            issue,
                            copy,
                            found.get(GitLabSyncConstants.extractNumericId(copy.externalRef())),
                            positioned.get(GitLabSyncConstants.extractNumericId(copy.externalRef())),
                            verifiedAuthor,
                            fullyRead))
                    .toList();
        } catch (RuntimeException unavailable) {
            log.warn(
                    "GitLab feedback copies could not be read back: workspaceId={}, copies={}, reason={}",
                    target.item().workspaceId(),
                    copies.size(),
                    reason(unavailable));
            return unavailable(copies);
        }
    }

    /** One unreadable note leaves the other copies of its package readable. */
    private static CopyReadback read(
            FeedbackTarget target,
            boolean issue,
            CopyReadRequest copy,
            @Nullable JsonNode note,
            @Nullable JsonNode positioned,
            String author,
            boolean complete) {
        try {
            return snapshot(target, issue, copy, note, positioned, author, complete);
        } catch (UnreadableCopyException unreadable) {
            log.warn(
                    "A GitLab feedback copy could not be read back: workspaceId={}, copyId={}, reason={}",
                    target.item().workspaceId(),
                    copy.copyId(),
                    unreadable.reason);
            return CopyReadback.refused(copy.copyId(), CopyReadback.Status.UNAVAILABLE);
        }
    }

    /** Another failure's message can quote the provider's answer, so only its type is logged. */
    private static String reason(RuntimeException failure) {
        return failure instanceof UnreadableCopyException unreadable
                ? unreadable.reason
                : failure.getClass().getSimpleName();
    }

    private static List<CopyReadback> unavailable(List<CopyReadRequest> copies) {
        return copies.stream()
                .map(copy -> CopyReadback.refused(copy.copyId(), CopyReadback.Status.UNAVAILABLE))
                .toList();
    }

    private static CopyReadback snapshot(
            FeedbackTarget target,
            boolean issue,
            CopyReadRequest copy,
            @Nullable JsonNode note,
            @Nullable JsonNode positioned,
            String author,
            boolean complete) {
        if (copy.anchor() != null && copy.threadRef() == null)
            throw new UnreadableCopyException("The stored copy has no thread");
        if (note == null) {
            if (!complete) throw new UnreadableCopyException("The note is not in the notes that were read");
            return CopyReadback.refused(copy.copyId(), CopyReadback.Status.GONE);
        }
        if (text(note.path("author"), "id") == null
                || !note.path("system").isBoolean()
                || !note.path("internal").isBoolean())
            throw new UnreadableCopyException("The note has no author or kind");
        if (!author.equals(text(note.path("author"), "id"))
                || note.path("system").asBoolean()
                || note.path("internal").asBoolean())
            return CopyReadback.refused(copy.copyId(), CopyReadback.Status.NOT_OWNED);
        var editor = note.path("lastEditedBy");
        if (editor.isMissingNode() || (!editor.isNull() && text(editor, "id") == null))
            throw new UnreadableCopyException("The note has no editor state");
        if (!editor.isNull() && !author.equals(text(editor, "id")))
            return CopyReadback.refused(copy.copyId(), CopyReadback.Status.HUMAN_EDITED);
        String body = text(note, "body");
        String rendered = text(note, "bodyHtml");
        if (body == null || rendered == null || body.length() > 128_000 || rendered.length() > 128_000)
            throw new UnreadableCopyException("The note has no body, or one that is too long");
        if (!ScmFeedbackFormatter.carries(body, copy.writeMarker()))
            return CopyReadback.refused(copy.copyId(), CopyReadback.Status.NOT_OWNED);
        if (!note.path("resolved").isBoolean()) throw new UnreadableCopyException("The note has no resolved state");
        boolean resolved = note.path("resolved").asBoolean();
        var discussion = note.path("discussion");
        if (copy.threadRef() != null && !copy.threadRef().equals(text(discussion, "id")))
            return CopyReadback.refused(copy.copyId(), CopyReadback.Status.NOT_OWNED);
        if (discussion.isObject()) {
            if (!discussion.path("notes").path("nodes").isArray()
                    || !discussion
                            .path("notes")
                            .path("pageInfo")
                            .path("hasNextPage")
                            .isBoolean())
                throw new UnreadableCopyException("The note's thread was not read completely");
            var notes = discussion.path("notes").path("nodes");
            // The command precedes our reply. Any further participation still protects the thread from edits.
            boolean commandReply = target.commandCommentId() != null
                    && copy.anchor() == null
                    && notes.size() == 2
                    && GitLabDiscussionNotes.identifies(
                            notes.path(0).path("id").asString(""), target.commandCommentId())
                    && notes.path(1).path("id").equals(note.path("id"));
            if ((notes.size() != 1 && !commandReply)
                    || discussion
                            .path("notes")
                            .path("pageInfo")
                            .path("hasNextPage")
                            .asBoolean()) return CopyReadback.refused(copy.copyId(), CopyReadback.Status.HUMAN_EDITED);
            if (!discussion.path("resolved").isBoolean())
                throw new UnreadableCopyException("The note's thread has no resolved state");
            resolved |= discussion.path("resolved").asBoolean();
        }
        FeedbackAnchor anchor = null;
        var status = CopyReadback.Status.FOUND;
        boolean outdated = false;
        var position = note.path("position");
        if (!position.isNull()) {
            if (!position.isObject() || issue) throw new UnreadableCopyException("The note has an unexpected position");
            String head = text(position.path("diffRefs"), "headSha");
            if (head == null || !GitLabDiffPositions.validSha(head))
                throw new UnreadableCopyException("The position has no valid head");
            outdated = !head.equals(ScmVersion.reviewedHead(target.version()));
            var cited = copy.anchor();
            boolean moved = outdated && cited != null && cited.ranged();
            anchor = anchor(position(positioned, note), cited, moved);
            if (moved) status = CopyReadback.Status.MOVED_BY_PROVIDER;
        }
        return new CopyReadback(copy.copyId(), status, body, rendered, anchor, resolved, outdated);
    }

    /**
     * The REST answers of the notes that have a position, by note. A send holds a lease while it reads, so all notes
     * share one wait, and a failure of GitLab itself ends it. A note that is gone has no answer.
     */
    private Map<Long, JsonNode> positioned(FeedbackTarget target, MrCoordinates item, Map<Long, JsonNode> observed) {
        var notes = observed.entrySet().stream()
                .filter(note -> note.getValue().path("position").isObject())
                .map(Map.Entry::getKey)
                .toList();
        if (notes.isEmpty()) return Map.of();
        long workspace = target.item().workspaceId();
        String server = targets.serverUrl(target, kind());
        String token = tokens.getAccessToken(workspace);
        return Objects.requireNonNull(Flux.fromIterable(notes)
                .flatMap(
                        id -> restNote(workspace, server, token, item, id).map(answer -> Map.entry(id, answer)),
                        CONCURRENT_POSITION_READS)
                .collectMap(Map.Entry::getKey, Map.Entry::getValue)
                .block(GRAPHQL_TIMEOUT));
    }

    private Mono<JsonNode> restNote(long workspace, String server, String token, MrCoordinates item, long id) {
        var uri = UriComponentsBuilder.fromUriString(server)
                .pathSegment(
                        "api",
                        "v4",
                        "projects",
                        item.projectPath(),
                        "merge_requests",
                        String.valueOf(item.iid()),
                        "notes",
                        String.valueOf(id))
                .build()
                .encode()
                .toUri();
        return rest.get()
                .uri(uri)
                .header("Authorization", "Bearer " + token)
                .attribute(GitLabGraphQlClientProvider.SCOPE_ID_ATTRIBUTE, workspace)
                .exchangeToMono(response -> {
                    provider.updateRateLimit(workspace, response.headers().asHttpHeaders());
                    if (response.statusCode().isSameCodeAs(HttpStatus.NOT_FOUND))
                        return response.releaseBody().then(Mono.<JsonNode>empty());
                    if (!response.statusCode().is2xxSuccessful()) return response.createError();
                    return response.bodyToMono(String.class).map(mapper::readTree);
                });
    }

    /** GraphQL omits range starts; the REST note must describe the same body, update and position to supply one. */
    private static JsonNode position(@Nullable JsonNode raw, JsonNode observed) {
        if (raw == null || !raw.isObject()) throw new UnreadableCopyException("GitLab did not return the note");
        if (!raw.path("body").equals(observed.path("body")))
            throw new UnreadableCopyException("The note's body changed between the two reads");
        if (!sameUpdate(text(raw, "updated_at"), text(observed, "updatedAt")))
            throw new UnreadableCopyException("The note was updated between the two reads");
        var position = raw.path("position");
        if (!samePosition(position, observed.path("position")))
            throw new UnreadableCopyException("The note's position changed between the two reads");
        return position;
    }

    /** REST times carry milliseconds and GraphQL times whole seconds, cut off, so the second is what both hold. */
    private static boolean sameUpdate(@Nullable String rest, @Nullable String graphQl) {
        return rest != null
                && graphQl != null
                && Instant.parse(rest)
                        .truncatedTo(ChronoUnit.SECONDS)
                        .equals(Instant.parse(graphQl).truncatedTo(ChronoUnit.SECONDS));
    }

    /** Every fact of the position that both answers hold, so a note that moved within one second is still refused. */
    private static boolean samePosition(JsonNode rest, JsonNode graphQl) {
        return rest.isObject()
                && Objects.equals(text(rest, "head_sha"), text(graphQl.path("diffRefs"), "headSha"))
                && Objects.equals(text(rest, "new_path"), text(graphQl, "newPath"))
                && Objects.equals(text(rest, "old_path"), text(graphQl, "oldPath"))
                && Objects.equals(line(rest, "new_line"), line(graphQl, "newLine"))
                && Objects.equals(line(rest, "old_line"), line(graphQl, "oldLine"));
    }

    /** An unchanged line has a number on each side, and the copy's own anchor says which of them it cites. */
    private static FeedbackAnchor anchor(JsonNode position, @Nullable FeedbackAnchor cited, boolean moved) {
        Integer next = line(position, "new_line");
        Integer previous = line(position, "old_line");
        boolean old = next == null || (previous != null && cited != null && cited.side() == CitationSide.OLD);
        CitationSide side = old ? CitationSide.OLD : CitationSide.NEW;
        String path = text(position, side == CitationSide.NEW ? "new_path" : "old_path");
        if (path == null) throw new UnreadableCopyException("The provider omitted the note's path");
        var range = position.path("line_range");
        Integer end = old ? previous : next;
        String field = old ? "old_line" : "new_line";
        // After a push GitLab updates the visible line but keeps both ends of the posted range.
        if (moved && cited != null) {
            if (end == null
                    || !path.equals(cited.path())
                    || side != cited.side()
                    || !Objects.equals(line(range.path("start"), field), cited.startLine())
                    || !Objects.equals(line(range.path("end"), field), cited.endLine()))
                throw new UnreadableCopyException("The moved note does not retain the posted range");
            return cited;
        }
        if (end == null) return new FeedbackAnchor(path, null, null, null);
        Integer start = null;
        if (!range.isNull() && !range.isMissingNode()) {
            start = line(range.path("start"), field);
            Integer last = line(range.path("end"), field);
            if (start == null || last == null || !end.equals(last))
                throw new UnreadableCopyException("The provider returned an incomplete range");
        }
        return new FeedbackAnchor(path, start == null ? end : start, end, side);
    }

    private static @Nullable Integer line(JsonNode node, String field) {
        var value = node.path(field);
        if (value.isNull() || value.isMissingNode()) return null;
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() <= 0)
            throw new UnreadableCopyException("The provider returned an invalid line");
        return value.asInt();
    }

    private static @Nullable String text(JsonNode node, String field) {
        var value = node.path(field);
        return value.isString() ? value.asString() : null;
    }

    /** A fact that this reader needs and GitLab did not give. The reason never quotes a note. */
    private static final class UnreadableCopyException extends RuntimeException {

        @Serial
        private static final long serialVersionUID = 1L;

        private final String reason;

        UnreadableCopyException(String reason) {
            super(reason);
            this.reason = reason;
        }
    }
}
