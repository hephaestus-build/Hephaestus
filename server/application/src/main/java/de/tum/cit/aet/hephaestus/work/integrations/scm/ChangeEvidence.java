package de.tum.cit.aet.hephaestus.work.integrations.scm;

import static de.tum.cit.aet.hephaestus.work.spi.EvidencePiece.UNAVAILABLE;
import static de.tum.cit.aet.hephaestus.work.spi.EvidenceReader.plain;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureFacts;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceFingerprint;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmLinks;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestChecksRecord;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.work.spi.ToolChangeEvidence;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ChangeEvidence implements EvidenceReader.Local {
    private static final Pattern BODY = Pattern.compile("context/comments[.]json#/(0|[1-9][0-9]?)/body");
    private static final Pattern SUGGESTION = Pattern.compile("\\A```suggestion\\r?\\n([^`]+?)\\r?\\n```\\s*\\z");
    private final List<ToolChangeEvidence> tools;
    private final RepositoryReadAccess access;
    private final ScmItemSourceAccess authors;
    private final ScmReferences references;
    private final IdentityProviderLookup providers;
    private final ReviewedDiff diffs;
    private final PullRequestContentSource comments;
    private final ScmCaptureConsent consent;
    private final ObjectMapper json;
    private final ScmLinks links;

    @Override
    public boolean supports(ItemKind kind) {
        return ScmItemEvents.CHANGES.contains(kind) || ScmItemEvents.ISSUE.equals(kind);
    }

    @Override
    public EvidencePiece read(Request request) {
        var item = request.item();
        long ws = item.workspaceId();
        var connection = item.connectionId();
        if (connection == null || item.sourceTool() == null) return UNAVAILABLE;
        var work = work(
                item,
                connection,
                item.sourceTool(),
                request.citation() == null
                        || PullRequestContentSource.CHECKS.equals(
                                request.citation().source()));
        if (work == null) return UNAVAILABLE;
        boolean issue = item.kind().equals(ScmItemEvents.ISSUE);
        boolean code = !issue
                && access.proof(
                                ws,
                                connection,
                                work.repositoryId(),
                                request.reader(),
                                Set.of(Feature.CHANGES, Feature.FILES))
                        .isPresent();
        if (!code
                && (request.citation() != null
                        || access.proof(
                                        ws,
                                        connection,
                                        work.repositoryId(),
                                        request.reader(),
                                        Set.of(issue ? Feature.ISSUES : Feature.CHANGES))
                                .isEmpty())) return UNAVAILABLE;
        var page = references.page(ws).onConnection(connection);
        var place =
                page.repository(work.providerId(), work.repositoryId(), plain(work.repositoryPath()), work.repoUrl());
        if (!(place instanceof Visible repo)
                || !item.sourceTool().equals(repo.origin().provider())) return UNAVAILABLE;
        var kind = ScmItemEvents.ISSUE.equals(item.kind()) ? item.kind() : ScmItemEvents.PULL_REQUEST;
        var citation = request.citation();
        if (citation == null) {
            if (!kind.equals(item.kind())
                    || !(page.work(
                                    work.providerId(),
                                    work.id(),
                                    kind,
                                    work.number(),
                                    plain(work.title()),
                                    work.url(),
                                    work.draft(),
                                    place)
                            instanceof Visible source)) return UNAVAILABLE;
            return header(source, work, code);
        }
        if (kind.equals(ScmItemEvents.ISSUE)) return UNAVAILABLE;
        if (!(page.work(work.providerId(), work.id(), kind, work.number(), null, work.url(), false, place)
                instanceof Visible source)) return UNAVAILABLE;
        if (PullRequestContentSource.CHECKS.equals(citation.source()))
            return checkedRun(request, work, source, citation);
        if (PullRequestContentSource.DIFF.equals(citation.source())) {
            var side = citation.side();
            if (side == null || citation.commit() == null)
                return changeReadable(request) ? citation.quoteOnly() : UNAVAILABLE;
            var result = diff(
                    request,
                    work,
                    source,
                    citation,
                    new ReviewedDiff.Location(
                            citation.path(),
                            side,
                            citation.startLine(),
                            citation.endLine(),
                            null,
                            null,
                            citation.commit()));
            if (result instanceof EvidencePiece.Diff shown
                    && request.fingerprints().containsKey(PullRequestContentSource.COMMENTS)) {
                var discussion = discussion(request, work, source, citation);
                if (discussion instanceof EvidencePiece.ReviewThread thread) return shown.withThread(thread);
            }
            return result;
        }
        if (!PullRequestContentSource.COMMENTS.equals(citation.source())) return UNAVAILABLE;
        return discussion(request, work, source, citation);
    }

    private ToolChangeEvidence.@Nullable Work work(ItemRef item, long connectionId, String tool, boolean header) {
        return tools.stream()
                .flatMap(from -> from.work(item.workspaceId(), connectionId, item.itemId(), tool, header).stream())
                .findFirst()
                .orElse(null);
    }

    private boolean boundedComments(long workspaceId, long connectionId, long changeId) {
        return tools.stream().anyMatch(tool -> tool.boundedComments(workspaceId, connectionId, changeId));
    }

    private List<ToolChangeEvidence.ThreadState> thread(
            long workspaceId, long connectionId, long changeId, long threadId) {
        return tools.stream()
                .flatMap(tool -> tool.thread(workspaceId, connectionId, changeId, threadId).stream())
                .toList();
    }

    private static final Pattern RUN = Pattern.compile(
            "context/checks[.]json#/head_check_runs/runs/(0|[1-9][0-9]{0,2})/(name|state|group|status|conclusion)");

    private EvidencePiece checkedRun(Request request, ToolChangeEvidence.Work work, Visible source, Citation citation) {
        var path = RUN.matcher(citation.path());
        var expected = request.fingerprints().get(PullRequestContentSource.CHECKS);
        var runs = checks(work.checks());
        var version = request.version().split(":", -1);
        if (expected == null
                || !path.matches()
                || runs == null
                || version.length < 5
                || !version[3].equals(work.sha())
                || !runs.sha().equals(work.sha())) return UNAVAILABLE;
        int index = Integer.parseInt(path.group(1));
        if (index >= runs.runs().size()) return UNAVAILABLE;
        var stored = json.createObjectNode()
                .put("head_ref_oid", work.sha())
                .put("head_check_state", work.state())
                .put("head_check_sha", work.checked())
                .put("merge_state_status", work.merge());
        stored.set("head_check_runs", json.valueToTree(runs));
        var record = PullRequestChecksRecord.mirrored(stored, json).orElseThrow();
        var state = new SourceCaptureState.Available(
                SourceContentState.NON_EMPTY,
                runs.complete() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL,
                new SourceCaptureFacts(Instant.EPOCH, null, null, null));
        if (!expected.equals(SourceFingerprint.of(
                json,
                PullRequestContentSource.CHECKS,
                state,
                Map.of(PullRequestContentSource.CHECKS_FILE, json.writeValueAsBytes(record))))) return UNAVAILABLE;
        var selected = record.path("head_check_runs").path("runs").path(index).path(path.group(2));
        if (!selected.isString() || !citation.matches(selected.asString())) return UNAVAILABLE;
        return new EvidencePiece.Header(
                "HEADER",
                source,
                runs.sha(),
                request.observedAt(),
                List.of(),
                null,
                null,
                List.of(check(
                        source,
                        runs.sha(),
                        request.observedAt(),
                        index,
                        runs.runs().get(index))));
    }

    private Visible check(Visible source, String sha, @Nullable Instant at, int index, HeadCheckRuns.Run run) {
        return new Visible(
                "AVAILABLE",
                source.id() + "/" + sha + "/" + at + "/" + index,
                "check",
                source.origin(),
                new ProviderReference.Noun("check", "checks"),
                null,
                plain(run.name()),
                null,
                links.check(source, run.url()),
                null,
                new ProviderReference.State(plain(run.state()), plain(run.state()), at),
                run.group() == null ? null : List.of(new ProviderReference.Fact("GROUP", plain(run.group()))),
                source.asPlace());
    }

    private EvidencePiece.Header header(Visible source, ToolChangeEvidence.Work work, boolean code) {
        var omissions = new ArrayList<String>();
        omissions.add("The stored header can differ from the version reviewed.");
        omissions.add("The current state isn’t available.");
        if (!code)
            return new EvidencePiece.Header(
                    "HEADER", source, null, work.observedAt(), omissions, null, null, List.of());
        var checks = new ArrayList<ProviderReference>();
        String sha = work.sha();
        if (sha != null && !sha.matches("[0-9a-f]{40}|[0-9a-f]{64}")) sha = null;
        if (ScmItemEvents.PULL_REQUEST.value().equals(source.kind())) {
            var runs = checks(work.checks());
            if (sha == null || runs == null || !runs.sha().equals(sha))
                omissions.add("Checks for this commit aren’t available.");
            else {
                for (var run : runs.runs()) {
                    if (checks.size() == 8) break;
                    checks.add(check(source, sha, runs.observedAt(), checks.size(), run));
                }
                if (!runs.complete() || checks.size() < runs.runs().size()) omissions.add("Some checks are missing.");
            }
        }
        return new EvidencePiece.Header(
                "HEADER",
                source,
                sha,
                work.observedAt(),
                omissions,
                branch(source, work.base(), "base"),
                branch(source, work.head(), "head"),
                checks);
    }

    private @Nullable HeadCheckRuns checks(@Nullable String value) {
        if (value == null) return null;
        try {
            var runs = json.readValue(value, HeadCheckRuns.class);
            return runs == null || runs.sha() == null || runs.observedAt() == null ? null : runs;
        } catch (JacksonException malformed) {
            return null;
        }
    }

    private static ProviderReference.@Nullable Visible branch(Visible source, @Nullable String name, String role) {
        if (name == null || name.isBlank() || name.length() > 256 || !name.equals(plain(name))) return null;
        return new Visible(
                "AVAILABLE",
                source.id() + "/" + role + "/" + name,
                "branch",
                source.origin(),
                new ProviderReference.Noun("branch", "branches"),
                name,
                name,
                null,
                null,
                null,
                null,
                null,
                source.asPlace());
    }

    private boolean changeReadable(Request request) {
        var items = List.of(request.item());
        return authors.partlyWithheld(items, SourceReadAudience.PROCESSING).isEmpty()
                && authors.partlyErased(items).isEmpty();
    }

    private EvidencePiece diff(
            Request request,
            ToolChangeEvidence.Work work,
            Visible source,
            Citation citation,
            ReviewedDiff.Location location) {
        if (!changeReadable(request)) return UNAVAILABLE;
        return diffs.open(
                new RepositoryKey(request.item().workspaceId(), work.repositoryId()),
                source,
                request,
                citation,
                location);
    }

    private EvidencePiece discussion(Request request, ToolChangeEvidence.Work work, Visible source, Citation citation) {
        long ws = request.item().workspaceId();
        var provider = providers.findById(work.providerId()).orElse(null);
        var kind = provider == null ? null : IntegrationKind.of(provider.type());
        String notes = work.notes();
        if ((notes != null && !"NONE".equals(notes))
                || provider == null
                || kind == null
                || ScmDiscussionSource.limitation(
                                kind, work.whole(), notes == null ? null : Issue.UnstoredNotes.valueOf(notes))
                        != null
                || request.item().connectionId() == null
                || !boundedComments(ws, request.item().connectionId(), work.id())) return UNAVAILABLE;
        var writers = new HashMap<Long, Long>();
        var record = comments.commentsForRead(work.id(), kind, user -> {
            if (user == null || user.getId() == null || !consent.mayRead(user, provider)) return true;
            writers.put(user.getNativeId(), user.getId());
            return false;
        });
        var state = new SourceCaptureState.Available(
                SourceContentState.NON_EMPTY,
                SourceCompleteness.COMPLETE,
                new SourceCaptureFacts(Instant.EPOCH, null, null, null));
        String expected = request.fingerprints().get(PullRequestContentSource.COMMENTS);
        if (expected == null
                || !expected.equals(SourceFingerprint.of(
                        json,
                        PullRequestContentSource.COMMENTS,
                        state,
                        Map.of("context/comments.json", json.writeValueAsBytes(record))))) return UNAVAILABLE;
        boolean direct = PullRequestContentSource.DIFF.equals(citation.source());
        var fields = request.version().split(":", -1);
        JsonNode row;
        if (direct) {
            JsonNode match = null;
            for (var entry : record) {
                if (!atHead(entry, fields)
                        || side(entry) != citation.side()
                        || !citation.path().equals(entry.path("path").asString(""))) continue;
                int number = entry.path("line").asInt(0);
                if (number < citation.startLine() || number > citation.endLine()) continue;
                if (match != null) return UNAVAILABLE;
                match = entry;
            }
            if (match == null) return UNAVAILABLE;
            row = match;
        } else {
            var path = BODY.matcher(citation.path());
            if (!path.matches()) return citation.quoteOnly();
            row = record.path(Integer.parseInt(path.group(1)));
            if (!citation.matches(row.path("body").asString(""))) return citation.quoteOnly();
        }
        long threadId = row.path("thread").asLong(0);
        var commentsById = new HashMap<Long, ToolChangeEvidence.ThreadState>();
        for (var stateOfComment : thread(ws, request.item().connectionId(), work.id(), threadId)) {
            if (commentsById.putIfAbsent(stateOfComment.commentId(), stateOfComment) != null) return UNAVAILABLE;
        }
        var thread = commentsById.get(row.path("id").asLong(0));
        if (thread == null) return UNAVAILABLE;
        int line = row.path("line").asInt(0);
        var side = side(row);
        boolean single = thread.startLine() == null || thread.startLine() == 0 || thread.startLine() == line;
        if (direct
                && (!single
                        || (side == CitationSide.OLD && !Objects.equals(citation.commit(), thread.originalCommit()))))
            return UNAVAILABLE;
        var turns = new ArrayList<EvidencePiece.Turn>();
        int selected = -1;
        for (var entry : record) {
            if (entry.path("thread").asLong(0) != threadId) continue;
            var linked = commentsById.get(entry.path("id").asLong(0));
            if (linked == null) continue;
            var turn = turn(source, entry, writers, links.comment(source, linked.url()));
            if (turn == null) continue;
            if (row.equals(entry)) selected = turns.size();
            turns.add(turn);
        }
        if (selected < 0) return UNAVAILABLE;
        int first = Math.max(0, selected - 2);
        var observed = thread.changedAt() != null ? thread.changedAt() : work.discussionAt();
        var discussion = new EvidencePiece.ReviewThread(
                "THREAD",
                source,
                request.version(),
                observed,
                List.of("Only nearby comments from the reviewed discussion appear here."),
                turns.subList(first, Math.min(turns.size(), selected + 3)),
                selected - first,
                observed == null ? null : "RESOLVED".equals(thread.state()),
                row.hasNonNull("path") ? plain(row.path("path").asString()) : null,
                side,
                line > 0 ? line : null);
        if (!direct && !request.discussion() && single && atHead(row, fields) && side != null) {
            var comment = turns.get(selected);
            var suggestion = SUGGESTION.matcher(comment.text());
            var location = new ReviewedDiff.Location(
                    row.path("path").asString(),
                    side,
                    line,
                    line,
                    comment,
                    side == CitationSide.NEW && suggestion.matches() ? suggestion.group(1) : null,
                    side == CitationSide.OLD ? thread.originalCommit() : fields[3]);
            var result = diff(request, work, source, citation, location);
            if (result instanceof EvidencePiece.Diff shown) return shown.withThread(discussion);
        }
        return discussion;
    }

    private static boolean atHead(JsonNode row, String[] fields) {
        return fields.length >= 5
                && fields[3].equals(row.path("commit_id").asString(""))
                && !row.path("outdated").asBoolean(false)
                && !row.has("in_reply_to")
                && row.path("line").asInt(0) > 0
                && !row.path("path").asString("").isBlank();
    }

    private static @Nullable CitationSide side(JsonNode row) {
        return switch (row.path("side").asString("")) {
            case "RIGHT" -> CitationSide.NEW;
            case "LEFT" -> CitationSide.OLD;
            default -> null;
        };
    }

    private static EvidencePiece.@Nullable Turn turn(
            Visible source, JsonNode row, Map<Long, Long> writers, @Nullable String url) {
        String body = row.path("body").asString("");
        String login = row.path("author").asString("");
        if (body.isBlank()
                || body.length() > 4096
                || plain(body).length() > 4096
                || login.isBlank()
                || login.length() > 128
                || !row.hasNonNull("id")
                || !row.hasNonNull("author_id")) return null;
        var message = new Visible(
                "AVAILABLE",
                row.path("id").asString(),
                "comment",
                source.origin(),
                new ProviderReference.Noun("comment", "comments"),
                null,
                null,
                null,
                url,
                null,
                null,
                null,
                source.asPlace());
        var writer = writers.get(row.path("author_id").asLong(0));
        if (writer == null) return null;
        var author = source.origin().person(writer.toString(), plain(login), null, null);
        var sent = row.hasNonNull("created_at")
                ? Instant.parse(row.path("created_at").asString())
                : null;
        return new EvidencePiece.Turn(message, author, plain(body), sent, null);
    }
}
