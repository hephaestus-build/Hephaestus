package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.TeamDiscussionRepository.MessageRow;
import de.tum.cit.aet.hephaestus.mentor.conversation.TeamDiscussionRepository.SourceRow;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamDiscussionDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO.TeamAnchorDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO.TeamAnswerUseDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO.TeamAuthorDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO.TeamChoicePointDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO.TeamCitationDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO.TeamMemberPartDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO.TeamMentorPartDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO.TeamOptionDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO.TeamRevisitConclusion;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO.TeamRevisitDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestionAnswers;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.TeamGuidanceReads;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ChoiceProblems;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewContentAvailability;
import de.tum.cit.aet.hephaestus.work.integration.core.api.TeamItemAttribution;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSnapshotElements;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamSnapshotElements.ElementRef;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ProjectTeamRecords;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The discussion of one team review, for the current members of its team (ADR 0167 decision 3). Every read asks the
 * content audience guard for the review, and this class adds no rule of its own about who reads. A reader whom the
 * guard refuses gets the same answer as for a review that does not exist, and so does every reader while the review's
 * content does not read: its submitted version has ended, or a restriction on its submitter applies, as on the review
 * routes. A read records nothing: no cursor, no seen marker, no delivery.
 *
 * <p>A message of Hephaestus reads as {@code STALE} when it was redacted or the reader cannot read something it
 * rests on, including what another message rests on. The cause is never in the answer.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamDiscussionReader {

    private final ContentAudienceGuard guard;
    private final TeamDiscussionRepository store;
    private final SubmittedVersions versions;
    private final TeamSnapshotElements snapshots;
    private final ChoiceProblems choices;
    private final ReviewContentAvailability reviewContent;
    private final TeamGuidanceReads guidance;
    private final TeamItemAttribution attribution;
    private final ProjectTeamRecords decisions;
    private final TeamDiscussionAuthors authors;
    private final ObjectMapper mapper;
    private final ObjectProvider<TeamQuestionAnswers> answering;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TeamDiscussionDTO read(long workspaceId, UUID reviewId, long reader, @Nullable String cursor, int size) {
        if (!guard.mayReadReview(workspaceId, reviewId, reader))
            throw new EntityNotFoundException("Review", reviewId.toString());
        // The discussion is the review's content: it reads only while the review's own content does.
        if (!reviewContent.available(workspaceId, reviewId))
            throw new EntityNotFoundException("Review", reviewId.toString());
        var thread = store.findThread(workspaceId, reviewId).orElse(null);
        if (thread == null) {
            if (cursor != null) throw invalidCursor(null);
            return new TeamDiscussionDTO(null, CursorPageDTO.empty());
        }
        var rows = store.findPage(workspaceId, thread.id(), after(thread.id(), cursor), size + 1);
        boolean more = rows.size() > size;
        var shown = more ? rows.subList(0, size) : rows;
        var roots = shown.stream()
                .filter(TeamDiscussionReader::canCompose)
                .map(MessageRow::id)
                .toList();
        List<MessageRow> evidence =
                roots.isEmpty() ? List.of() : store.findReachable(workspaceId, thread.teamId(), roots);
        var sources = sourcesOf(workspaceId, thread.teamId(), evidence);
        var facts = new Facts(workspaceId, reader, thread.teamId(), shown, evidence, sources);
        var entries = new ArrayList<TeamEntryDTO>(shown.size());
        for (var row : shown) entries.add(entry(row, facts));
        return new TeamDiscussionDTO(
                thread.id(),
                new CursorPageDTO<>(
                        entries, more ? encode(thread.id(), shown.getLast().seq()) : null));
    }

    private Map<UUID, List<SourceRow>> sourcesOf(long workspaceId, UUID teamId, List<MessageRow> evidence) {
        var ids = evidence.stream()
                .filter(TeamDiscussionReader::canCompose)
                .map(MessageRow::id)
                .toList();
        if (ids.isEmpty()) return Map.of();
        return store.findSources(workspaceId, teamId, ids).stream()
                .collect(Collectors.groupingBy(SourceRow::messageId, LinkedHashMap::new, Collectors.toList()));
    }

    private static TeamEntryDTO entry(MessageRow row, Facts facts) {
        var kind = TeamMessageKind.valueOf(row.kind());
        boolean members = kind == TeamMessageKind.MEMBER;
        return new TeamEntryDTO(
                row.id(),
                row.seq(),
                kind,
                row.createdAt(),
                members ? member(row, facts) : null,
                members ? null : mentor(row, facts));
    }

    private static TeamMentorPartDTO mentor(MessageRow row, Facts facts) {
        if (row.redactedAt() != null) return unshown(TeamEntryDTO.Status.STALE);
        if (!composed(row)) return unshown(TeamEntryDTO.Status.NOT_COMPOSED);
        var content = facts.visibleContent.get(row.id());
        if (content == null) return unshown(TeamEntryDTO.Status.STALE);
        return new TeamMentorPartDTO(
                TeamEntryDTO.Status.COMPOSED,
                row.body(),
                content.citations(),
                content.choice(),
                content.revisits(),
                content.use());
    }

    private static TeamMentorPartDTO unshown(TeamEntryDTO.Status status) {
        return new TeamMentorPartDTO(status, null, List.of(), null, List.of(), TeamAnswerUseDTO.NONE);
    }

    private static TeamMemberPartDTO member(MessageRow row, Facts facts) {
        var view = facts.visibleAuthor(row);
        if (view == null) return new TeamMemberPartDTO(null, null, true, null);
        long id = view.id();
        var author = new TeamAuthorDTO(id, view.displayName(), id == facts.reader, !facts.currentAuthors.contains(id));
        return new TeamMemberPartDTO(author, row.body(), false, facts.answerStates.get(row.id()));
    }

    private static boolean mentorKind(MessageRow row) {
        return !TeamMessageKind.MEMBER.name().equals(row.kind());
    }

    private static boolean composed(MessageRow row) {
        return "COMPOSED".equals(row.status());
    }

    private static boolean canCompose(MessageRow row) {
        return mentorKind(row) && row.redactedAt() == null && composed(row);
    }

    private static long after(UUID threadId, @Nullable String cursor) {
        if (cursor == null) return 0;
        String prefix = threadId + ":";
        try {
            String decoded = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            if (decoded.startsWith(prefix)) {
                long seq = Long.parseLong(decoded.substring(prefix.length()));
                if (seq > 0) return seq;
            }
        } catch (IllegalArgumentException invalid) {
            throw invalidCursor(invalid);
        }
        throw invalidCursor(null);
    }

    private static ResponseStatusException invalidCursor(@Nullable Throwable cause) {
        return new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "The cursor is not valid. Reload the discussion and try again.", cause);
    }

    private static String encode(UUID threadId, long seq) {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString((threadId + ":" + seq).getBytes(StandardCharsets.UTF_8));
    }

    /** What one read needs to decide the messages of one page, each looked up once for the whole page. */
    private final class Facts {
        private final long reader;
        private final Set<UUID> readableResults;
        private final Map<UUID, Long> itemOfVersion;
        private final Map<UUID, UUID> decisionVersions;
        private final TeamItemAttribution.Read attributed;
        private final long workspaceId;
        private final Map<SubmittedVersions.Ref, SubmittedVersions.State> states;
        private final Map<SubmittedVersions.Ref, Integer> numbers;
        private final Map<ElementRef, TeamSnapshotElements.Located> located;
        private final Map<UUID, ChoiceProblems.Evidence> problems;
        private final Set<UUID> readableGuidance;
        private final Set<Long> currentAuthors;
        private final Map<Long, AccountDirectory.AccountView> views;
        private final Map<UUID, TeamQuestionAnswers.AnswerState> answerStates;
        private final Map<UUID, Content> visibleContent = new HashMap<>();

        Facts(
                long workspaceId,
                long reader,
                UUID teamId,
                List<MessageRow> shown,
                List<MessageRow> evidence,
                Map<UUID, List<SourceRow>> sources) {
            this.workspaceId = workspaceId;
            this.reader = reader;
            var all = sources.values().stream().flatMap(List::stream).toList();
            var problemIds = new HashSet<>(ids(all, TeamMessageSourceKind.PROBLEM));
            evidence.stream()
                    .map(MessageRow::choiceProblemId)
                    .filter(Objects::nonNull)
                    .forEach(problemIds::add);
            this.problems = choices.findIn(workspaceId, problemIds);
            var resultIds = new HashSet<>(ids(all, TeamMessageSourceKind.RESULT));
            problems.values().forEach(problem -> resultIds.add(problem.resultId()));
            this.readableResults = new HashSet<>(guard.readableObservations(workspaceId, resultIds, reader));
            // The guard asks only who reads. A result of a withheld review, or of an erasure, is withheld too.
            readableResults.removeAll(reviewContent.withheldResults(workspaceId, readableResults));
            this.readableGuidance = ids(all, TeamMessageSourceKind.ADVICE).stream()
                    .filter(id -> switch (guidance.revision(workspaceId, teamId, id, reader)
                            .state()) {
                        case READABLE, SUPERSEDED, RETIRED -> true;
                        case UNAVAILABLE, STALE, MISSING -> false;
                    })
                    .collect(Collectors.toSet());
            var anchors = all.stream()
                    .filter(source -> source.anchorSnapshotId() != null && source.anchorElementId() != null)
                    .map(source -> new ElementRef(
                            Objects.requireNonNull(source.anchorSnapshotId()),
                            Objects.requireNonNull(source.anchorElementId())))
                    .collect(Collectors.toSet());
            this.located = snapshots.locate(workspaceId, teamId, anchors);
            var versionIds = new HashSet<>(ids(all, TeamMessageSourceKind.VERSION));
            located.values().forEach(place -> versionIds.add(place.versionId()));
            this.decisionVersions =
                    decisions.decisionVersions(workspaceId, teamId, ids(all, TeamMessageSourceKind.DECISION));
            versionIds.addAll(decisionVersions.values());
            this.itemOfVersion = versionIds.isEmpty() ? Map.of() : versions.itemsOf(workspaceId, versionIds);
            var refs = itemOfVersion.entrySet().stream()
                    .map(version -> new SubmittedVersions.Ref(version.getValue(), version.getKey()))
                    .toList();
            this.states = refs.isEmpty() ? Map.of() : versions.states(workspaceId, refs);
            this.numbers = refs.isEmpty() ? Map.of() : versions.numbers(workspaceId, refs);
            this.attributed = attribution.check(workspaceId, itemOfVersion.values());
            var pageAuthors = authorsOf(shown);
            var authorIds = authorsOf(evidence);
            authorIds.addAll(pageAuthors);
            var read = authors.read(workspaceId, teamId, authorIds, !pageAuthors.isEmpty());
            this.views = read.views();
            this.currentAuthors = read.current();
            var questions = shown.stream()
                    .filter(row -> !mentorKind(row) && visibleAuthor(row) != null)
                    .map(MessageRow::id)
                    .toList();
            var answers = questions.isEmpty() ? null : answering.getIfAvailable();
            this.answerStates = answers == null ? Map.of() : answers.states(workspaceId, teamId, questions);
            resolveMessages(evidence, sources);
        }

        private static Set<Long> authorsOf(List<MessageRow> rows) {
            return rows.stream()
                    .filter(row -> !mentorKind(row) && row.redactedAt() == null && row.body() != null)
                    .map(MessageRow::authorAccountId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toCollection(HashSet::new));
        }

        private AccountDirectory.@Nullable AccountView visibleAuthor(MessageRow row) {
            var id = row.authorAccountId();
            if (row.redactedAt() != null || row.body() == null || id == null) return null;
            var view = views.get(id);
            return view == null || view.erased() ? null : view;
        }

        /** Each readable message satisfies its dependants. Missing, unreadable and circular sources never do. */
        private void resolveMessages(List<MessageRow> evidence, Map<UUID, List<SourceRow>> sources) {
            var candidates = new HashMap<UUID, Content>();
            var waiting = new HashMap<UUID, Integer>();
            var dependants = new HashMap<UUID, List<UUID>>();
            var ready = new ArrayDeque<UUID>();
            for (var row : evidence) {
                if (!mentorKind(row)) {
                    if (visibleAuthor(row) != null) ready.add(row.id());
                    continue;
                }
                if (!canCompose(row)) continue;
                var inputs = sources.getOrDefault(row.id(), List.of());
                var content = content(row, inputs);
                if (content == null) continue;
                candidates.put(row.id(), content);
                var targets = ids(inputs, TeamMessageSourceKind.MESSAGE);
                if (targets.isEmpty()) ready.add(row.id());
                else waiting.put(row.id(), targets.size());
                for (UUID target : targets)
                    dependants.computeIfAbsent(target, id -> new ArrayList<>()).add(row.id());
            }
            while (!ready.isEmpty()) {
                UUID id = ready.remove();
                var content = candidates.get(id);
                if (content != null) visibleContent.put(id, content);
                for (UUID dependant : dependants.getOrDefault(id, List.of())) {
                    int remaining = Objects.requireNonNull(waiting.get(dependant)) - 1;
                    waiting.put(dependant, remaining);
                    if (remaining == 0) ready.add(dependant);
                }
            }
        }

        /** The content of a composed message, or null when it reads as stale for this reader. */
        @Nullable
        Content content(MessageRow row, List<SourceRow> sources) {
            var byOrdinal =
                    sources.stream().collect(Collectors.toMap(SourceRow::ordinal, Function.identity(), (a, b) -> a));
            for (var source : sources) {
                if (!stands(source)) return null;
            }
            if (row.choiceProblemId() != null) {
                var problem = problems.get(row.choiceProblemId());
                if (problem == null
                        || !Long.valueOf(problem.practiceId()).equals(row.choicePracticeId())
                        || !readableResults.contains(problem.resultId())) return null;
            }
            try {
                var cited = new ArrayList<TeamCitationDTO>();
                for (var source : sources) {
                    if (!source.cited() || !placed(source)) continue;
                    var citation = citation(source);
                    if (citation == null) return null;
                    cited.add(citation);
                }
                var choice = choice(row, byOrdinal);
                var revisits = revisits(row, byOrdinal);
                return new Content(List.copyOf(cited), choice, revisits, use(sources));
            } catch (Unreadable unreadable) {
                return null;
            }
        }

        private boolean stands(SourceRow source) {
            return switch (kind(source)) {
                case RESULT -> readableResults.contains(UUID.fromString(source.refId()));
                case PROBLEM -> {
                    var problem = problems.get(UUID.fromString(source.refId()));
                    yield problem != null && readableResults.contains(problem.resultId());
                }
                case ADVICE -> readableGuidance.contains(UUID.fromString(source.refId()));
                case VERSION -> available(UUID.fromString(source.refId()));
                case REVIEW -> reviewContent.available(workspaceId, UUID.fromString(source.refId()));
                case DECISION -> {
                    var version = decisionVersions.get(UUID.fromString(source.refId()));
                    yield version != null && available(version);
                }
                // MESSAGE edges are resolved after every message's own sources are checked.
                case MESSAGE -> true;
                case SUMMARY -> false;
            };
        }

        private boolean available(UUID versionId) {
            var item = itemOfVersion.get(versionId);
            return item != null
                    && attributed.allows(workspaceId, item)
                    && states.get(new SubmittedVersions.Ref(item, versionId)) == SubmittedVersions.State.AVAILABLE;
        }

        /**
         * Whether the source is a result at a place in the work. A cited result without one points at no element: the
         * message still rests on it, but there is no place to list or to open.
         */
        private static boolean placed(SourceRow source) {
            return kind(source) == TeamMessageSourceKind.RESULT
                    && source.anchorSnapshotId() != null
                    && source.anchorElementId() != null;
        }

        private @Nullable TeamCitationDTO citation(SourceRow source) {
            if (source.anchorSnapshotId() == null || source.anchorElementId() == null) return null;
            var place = located.get(new ElementRef(source.anchorSnapshotId(), source.anchorElementId()));
            if (place == null || !available(place.versionId())) return null;
            var item = itemOfVersion.get(place.versionId());
            if (item == null) return null;
            var ref = new SubmittedVersions.Ref(item, place.versionId());
            var number = numbers.get(ref);
            if (number == null) return null;
            return new TeamCitationDTO(
                    UUID.fromString(source.refId()),
                    new TeamAnchorDTO(
                            place.versionId(),
                            number,
                            source.anchorSnapshotId(),
                            source.anchorElementId(),
                            place.label()),
                    true);
        }

        private @Nullable TeamChoicePointDTO choice(MessageRow row, Map<Integer, SourceRow> byOrdinal)
                throws Unreadable {
            if (row.choice() == null || row.choiceProblemId() == null) return null;
            try {
                JsonNode json = mapper.readTree(row.choice());
                var options = new ArrayList<TeamOptionDTO>();
                for (var option : json.path("options"))
                    options.add(new TeamOptionDTO(
                            option.path("id").asString(), option.path("text").asString()));
                return new TeamChoicePointDTO(
                        row.choiceProblemId(),
                        List.copyOf(options),
                        citations(json.path("citationOrdinals"), byOrdinal));
            } catch (JacksonException | IllegalArgumentException malformed) {
                throw new Unreadable(malformed);
            }
        }

        private List<TeamRevisitDTO> revisits(MessageRow row, Map<Integer, SourceRow> byOrdinal) throws Unreadable {
            if (row.revisits() == null) return List.of();
            try {
                var revisits = new ArrayList<TeamRevisitDTO>();
                for (var revisit : mapper.readTree(row.revisits())) {
                    revisits.add(new TeamRevisitDTO(
                            UUID.fromString(revisit.path("decisionId").asString()),
                            UUID.fromString(revisit.path("decisionRecordId").asString()),
                            TeamRevisitConclusion.valueOf(
                                    revisit.path("conclusion").asString()),
                            revisit.path("statement").asString(),
                            citations(revisit.path("citationOrdinals"), byOrdinal)));
                }
                return List.copyOf(revisits);
            } catch (JacksonException | IllegalArgumentException malformed) {
                throw new Unreadable(malformed);
            }
        }

        /** The places that the ordinals name, in order. */
        private List<TeamCitationDTO> citations(JsonNode ordinals, Map<Integer, SourceRow> byOrdinal)
                throws Unreadable {
            var citations = new ArrayList<TeamCitationDTO>();
            for (var ordinal : ordinals) {
                var source = byOrdinal.get(ordinal.asInt(-1));
                if (source == null) throw new Unreadable();
                if (!placed(source)) continue;
                var citation = citation(source);
                if (citation == null) throw new Unreadable();
                citations.add(citation);
            }
            return citations;
        }

        private static TeamAnswerUseDTO use(List<SourceRow> sources) {
            return new TeamAnswerUseDTO(
                    count(sources, TeamMessageSourceKind.RESULT),
                    count(sources, TeamMessageSourceKind.DECISION),
                    count(sources, TeamMessageSourceKind.MESSAGE));
        }

        /** The rows of one kind that the message rests on. A result cited at several places counts once. */
        private static int count(List<SourceRow> sources, TeamMessageSourceKind kind) {
            return (int) sources.stream()
                    .filter(source -> kind(source) == kind)
                    .map(SourceRow::refId)
                    .distinct()
                    .count();
        }

        private static List<UUID> ids(List<SourceRow> sources, TeamMessageSourceKind kind) {
            return sources.stream()
                    .filter(source -> kind(source) == kind)
                    .map(source -> UUID.fromString(source.refId()))
                    .distinct()
                    .sorted(Comparator.naturalOrder())
                    .toList();
        }
    }

    private static TeamMessageSourceKind kind(SourceRow source) {
        return TeamMessageSourceKind.valueOf(source.kind());
    }

    private record Content(
            List<TeamCitationDTO> citations,
            @Nullable TeamChoicePointDTO choice,
            List<TeamRevisitDTO> revisits,
            TeamAnswerUseDTO use) {}

    /** The message cannot be shown whole to this reader: it reads as stale. */
    private static final class Unreadable extends Exception {
        private static final long serialVersionUID = 1L;

        Unreadable() {
            this(null);
        }

        Unreadable(@Nullable Throwable cause) {
            super(null, cause, false, false);
        }
    }
}
