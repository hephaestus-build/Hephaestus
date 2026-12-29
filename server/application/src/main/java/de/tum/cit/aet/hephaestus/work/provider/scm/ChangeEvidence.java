package de.tum.cit.aet.hephaestus.work.provider.scm;

import static de.tum.cit.aet.hephaestus.work.spi.EvidencePieceDTO.UNAVAILABLE;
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
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePieceDTO;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    private final ScmEvidenceStore store;
    private final RepositoryReadAccess access;
    private final ScmItemSourceAccess authors;
    private final ScmReferences references;
    private final IdentityProviderLookup providers;
    private final ReviewedDiff diffs;
    private final PullRequestContentSource comments;
    private final ScmCaptureConsent consent;
    private final ObjectMapper json;

    @Override
    public boolean supports(ItemKind kind) {
        return ScmItemEvents.CHANGES.contains(kind) || ScmItemEvents.ISSUE.equals(kind);
    }

    @Override
    public EvidencePieceDTO read(Request request) {
        var item = request.item();
        long ws = item.workspaceId();
        var work = store.work(
                        ws,
                        item.itemId(),
                        ScmItemEvents.PULL_REQUEST_REVIEW.value(),
                        ScmItemEvents.PULL_REQUEST.value(),
                        ScmItemEvents.REPOSITORY.value(),
                        request.citation() == null)
                .orElse(null);
        if (work == null
                || !access.confirmedForAll(ws, List.of(work.repositoryId()), () -> List.of(request.reader()))
                        .contains(work.repositoryId())) return UNAVAILABLE;
        var page = references.page(ws);
        var place = page.repository(work.providerId(), work.repositoryId(), plain(work.repositoryPath()));
        if (!(place instanceof Visible)) return UNAVAILABLE;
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
                                    null,
                                    work.draft(),
                                    place)
                            instanceof Visible source)) return UNAVAILABLE;
            return header(source, work);
        }
        if (kind.equals(ScmItemEvents.ISSUE)) return UNAVAILABLE;
        if (!(page.work(work.providerId(), work.id(), kind, work.number(), null, null, false, place)
                instanceof Visible source)) return UNAVAILABLE;
        if (PullRequestContentSource.DIFF.equals(citation.source())) {
            var side = citation.side();
            if (side == null || citation.commit() == null)
                return changeReadable(request) ? citation.quoteOnly() : UNAVAILABLE;
            return diff(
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
        }
        if (!PullRequestContentSource.COMMENTS.equals(citation.source())) return UNAVAILABLE;
        return discussion(request, work, source, citation);
    }

    private EvidencePieceDTO.Header header(Visible source, ScmEvidenceStore.Work work) {
        var omissions = new ArrayList<String>();
        omissions.add("The stored header can differ from the version reviewed.");
        omissions.add("The current state isn’t available.");
        var checks = new ArrayList<ProviderReference>();
        String sha = work.sha();
        if (sha != null && !sha.matches("[0-9a-f]{40}|[0-9a-f]{64}")) sha = null;
        if (ScmItemEvents.PULL_REQUEST.value().equals(source.kind())) {
            var runs = checks(work.checks());
            if (runs == null || !runs.sha().equals(sha)) omissions.add("Checks for this commit aren’t available.");
            else {
                for (var run : runs.runs()) {
                    if (checks.size() == 8) break;
                    checks.add(new Visible(
                            "AVAILABLE",
                            source.id() + "/" + sha + "/" + runs.observedAt() + "/" + checks.size(),
                            "check",
                            source.origin(),
                            new ProviderReference.Noun("check", "checks"),
                            null,
                            plain(run.name()),
                            null,
                            null,
                            null,
                            new ProviderReference.State(plain(run.state()), plain(run.state()), runs.observedAt()),
                            run.group() == null
                                    ? null
                                    : List.of(new ProviderReference.Fact("GROUP", plain(run.group()))),
                            source.asPlace()));
                }
                if (!runs.complete() || checks.size() < runs.runs().size()) omissions.add("Some checks are missing.");
            }
        }
        return new EvidencePieceDTO.Header(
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

    private EvidencePieceDTO diff(
            Request request,
            ScmEvidenceStore.Work work,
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

    private EvidencePieceDTO discussion(
            Request request, ScmEvidenceStore.Work work, Visible source, Citation citation) {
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
                || !store.boundedComments(ws, work.id(), ScmItemEvents.PULL_REQUEST.value())) return UNAVAILABLE;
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
        var path = BODY.matcher(citation.path());
        if (!path.matches()) return citation.quoteOnly();
        var row = record.path(Integer.parseInt(path.group(1)));
        var comment = turn(source, row, writers);
        if (comment == null) return UNAVAILABLE;
        if (!citation.matches(row.path("body").asString(""))) return citation.quoteOnly();
        long threadId = row.path("thread").asLong(0);
        var thread = store.thread(
                        ws,
                        work.id(),
                        ScmItemEvents.PULL_REQUEST.value(),
                        threadId,
                        row.path("id").asLong(0))
                .orElse(null);
        if (thread == null) return UNAVAILABLE;
        int line = row.path("line").asInt(0);
        var fields = request.version().split(":", -1);
        if (!request.discussion()
                && line > 0
                && fields.length >= 5
                && fields[3].equals(row.path("commit_id").asString(""))
                && !row.path("outdated").asBoolean(false)
                && !row.has("in_reply_to")
                && row.hasNonNull("side")
                && row.hasNonNull("path")
                && (thread.startLine() == null || thread.startLine() == 0 || thread.startLine() == line)) {
            var side = "RIGHT".equals(row.path("side").asString()) ? CitationSide.NEW : CitationSide.OLD;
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
            if (result instanceof EvidencePieceDTO.Diff) return result;
        }
        var turns = new ArrayList<EvidencePieceDTO.Turn>();
        int selected = -1;
        for (var entry : record) {
            if (entry.path("thread").asLong(0) != threadId) continue;
            var turn = turn(source, entry, writers);
            if (turn == null) continue;
            if (row.equals(entry)) selected = turns.size();
            turns.add(turn);
        }
        if (selected < 0) return UNAVAILABLE;
        int first = Math.max(0, selected - 2);
        var observed = thread.changedAt() != null ? thread.changedAt() : work.discussionAt();
        return new EvidencePieceDTO.ReviewThread(
                "THREAD",
                source,
                request.version(),
                observed,
                List.of("Only nearby comments from the reviewed discussion appear here."),
                turns.subList(first, Math.min(turns.size(), selected + 3)),
                selected - first,
                observed == null ? null : "RESOLVED".equals(thread.state()));
    }

    private static EvidencePieceDTO.@Nullable Turn turn(Visible source, JsonNode row, Map<Long, Long> writers) {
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
                null,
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
        return new EvidencePieceDTO.Turn(message, author, plain(body), sent);
    }
}
