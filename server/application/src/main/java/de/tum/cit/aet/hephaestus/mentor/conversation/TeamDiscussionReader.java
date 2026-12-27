package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.mentor.conversation.TeamDiscussionRepository.MessageRow;
import de.tum.cit.aet.hephaestus.mentor.conversation.TeamDiscussionRepository.SourceRow;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamDiscussionDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO.TeamAnchorDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO.TeamAnswerUseDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamEntryDTO.TeamCitationDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemResults;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewContentAvailability;
import de.tum.cit.aet.hephaestus.work.api.TeamItemAttribution;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.spi.TeamSnapshotElements;
import de.tum.cit.aet.hephaestus.work.spi.TeamSnapshotElements.ElementRef;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * The discussion of one team review, for the current members of its team (ADR 0167 decision 3). Every read asks the
 * content audience guard for the review, and this class adds no rule of its own about who reads. A reader whom the
 * guard refuses gets the same answer as for a review that does not exist, and so does every reader while the review's
 * content does not read: its submitted version has ended, or a restriction on its submitter applies, as on the review
 * routes. A read records nothing: no cursor, no seen marker, no delivery.
 *
 * <p>A message of Hephaestus reads as {@code STALE} when it was redacted or the reader cannot read something it
 * rests on. The cause is never in the answer.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamDiscussionReader {

    private final ContentAudienceGuard guard;
    private final TeamDiscussionRepository store;
    private final SubmittedVersions versions;
    private final TeamSnapshotElements snapshots;
    private final ProblemResults problemResults;
    private final ReviewContentAvailability reviewContent;
    private final TeamItemAttribution attribution;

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
        var composed = shown.stream()
                .filter(row -> row.redactedAt() == null && composed(row))
                .toList();
        var sources = sourcesOf(workspaceId, thread.teamId(), composed);
        var facts = new Facts(workspaceId, reader, thread.teamId(), sources);
        var entries = new ArrayList<TeamEntryDTO>(shown.size());
        for (var row : shown) entries.add(entry(row, sources.getOrDefault(row.id(), List.of()), facts));
        return new TeamDiscussionDTO(
                thread.id(),
                new CursorPageDTO<>(
                        entries, more ? encode(thread.id(), shown.getLast().seq()) : null));
    }

    private Map<UUID, List<SourceRow>> sourcesOf(long workspaceId, UUID teamId, List<MessageRow> composed) {
        var ids = composed.stream().map(MessageRow::id).toList();
        if (ids.isEmpty()) return Map.of();
        return store.findSources(workspaceId, teamId, ids).stream()
                .collect(Collectors.groupingBy(SourceRow::messageId, LinkedHashMap::new, Collectors.toList()));
    }

    private static TeamEntryDTO entry(MessageRow row, List<SourceRow> sources, Facts facts) {
        if (row.redactedAt() != null) return unshown(row, TeamEntryDTO.Status.STALE);
        if (!composed(row)) return unshown(row, TeamEntryDTO.Status.NOT_COMPOSED);
        var content = facts.content(sources);
        if (content == null) return unshown(row, TeamEntryDTO.Status.STALE);
        return new TeamEntryDTO(
                row.id(),
                row.seq(),
                row.createdAt(),
                TeamEntryDTO.Status.COMPOSED,
                row.body(),
                content.citations(),
                content.use());
    }

    private static TeamEntryDTO unshown(MessageRow row, TeamEntryDTO.Status status) {
        return new TeamEntryDTO(row.id(), row.seq(), row.createdAt(), status, null, List.of(), TeamAnswerUseDTO.NONE);
    }

    private static boolean composed(MessageRow row) {
        return "COMPOSED".equals(row.status());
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
        private final Set<UUID> readableResults;
        private final Map<UUID, Long> itemOfVersion;
        private final TeamItemAttribution.Read attributed;
        private final long workspaceId;
        private final Map<SubmittedVersions.Ref, SubmittedVersions.State> states;
        private final Map<SubmittedVersions.Ref, Integer> numbers;
        private final Map<ElementRef, TeamSnapshotElements.Located> located;
        private final Map<UUID, UUID> resultOfProblem;

        Facts(long workspaceId, long reader, UUID teamId, Map<UUID, List<SourceRow>> sources) {
            this.workspaceId = workspaceId;
            var all = sources.values().stream().flatMap(List::stream).toList();
            this.resultOfProblem = problemResults.resultsOf(workspaceId, ids(all, TeamMessageSourceKind.PROBLEM));
            var resultIds = new HashSet<>(ids(all, TeamMessageSourceKind.RESULT));
            resultIds.addAll(resultOfProblem.values());
            this.readableResults = new HashSet<>(guard.readableObservations(workspaceId, resultIds, reader));
            // The guard asks only who reads. A result of a withheld review, or of an erasure, is withheld too.
            readableResults.removeAll(reviewContent.withheldResults(workspaceId, readableResults));
            var anchors = all.stream()
                    .filter(source -> source.anchorSnapshotId() != null && source.anchorElementId() != null)
                    .map(source -> new ElementRef(
                            Objects.requireNonNull(source.anchorSnapshotId()),
                            Objects.requireNonNull(source.anchorElementId())))
                    .collect(Collectors.toSet());
            this.located = snapshots.locate(workspaceId, teamId, anchors);
            var versionIds = new HashSet<>(ids(all, TeamMessageSourceKind.VERSION));
            located.values().forEach(place -> versionIds.add(place.versionId()));
            this.itemOfVersion = versionIds.isEmpty() ? Map.of() : versions.itemsOf(workspaceId, versionIds);
            var refs = itemOfVersion.entrySet().stream()
                    .map(version -> new SubmittedVersions.Ref(version.getValue(), version.getKey()))
                    .toList();
            this.states = refs.isEmpty() ? Map.of() : versions.states(workspaceId, refs);
            this.numbers = refs.isEmpty() ? Map.of() : versions.numbers(workspaceId, refs);
            this.attributed = attribution.check(workspaceId, itemOfVersion.values());
        }

        /** The content of a composed message, or null when it reads as stale for this reader. */
        @Nullable
        Content content(List<SourceRow> sources) {
            for (var source : sources) {
                if (!stands(source)) return null;
            }
            var cited = new ArrayList<TeamCitationDTO>();
            for (var source : sources) {
                if (!source.cited() || !placed(source)) continue;
                var citation = citation(source);
                if (citation == null) return null;
                cited.add(citation);
            }
            return new Content(List.copyOf(cited), new TeamAnswerUseDTO(count(sources, TeamMessageSourceKind.RESULT)));
        }

        private boolean stands(SourceRow source) {
            return switch (kind(source)) {
                case RESULT -> readableResults.contains(UUID.fromString(source.refId()));
                case PROBLEM -> {
                    var result = resultOfProblem.get(UUID.fromString(source.refId()));
                    yield result != null && readableResults.contains(result);
                }
                case VERSION -> available(UUID.fromString(source.refId()));
                case REVIEW -> reviewContent.available(workspaceId, UUID.fromString(source.refId()));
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

    private record Content(List<TeamCitationDTO> citations, TeamAnswerUseDTO use) {}
}
