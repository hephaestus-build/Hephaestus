package de.tum.cit.aet.hephaestus.reviews.result;

import static de.tum.cit.aet.hephaestus.work.spi.EvidencePiece.UNAVAILABLE;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.dto.EvidenceCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.admission.CitationVerification;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OpenEvidence {
    public enum Piece {
        CITATION,
        PROBLEM,
        QUESTION,
        EXAMPLE,
        HEADER,
        COMMENT
    }

    private final CurrentDeveloperLookup developer;
    private final StandingWorkspaceAccess access;
    private final ResultRepository results;
    private final ProblemRepository problems;
    private final EvidenceAuthorization authorization;
    private final ProductItemQuery items;
    private final ReviewPracticeRepository practices;
    private final List<EvidenceReader> readers;
    private final JsonMapper json;
    private final ResultComment feedback;
    private final Snapshot snapshot;

    @Service
    @ConditionalOnServerRole
    static class Snapshot {
        @Transactional(
                readOnly = true,
                isolation = Isolation.REPEATABLE_READ,
                timeout = PageReadSnapshot.TIMEOUT_SECONDS)
        public <T> T read(Supplier<T> read) {
            return read.get();
        }
    }

    private record Selection(UUID reviewId, EvidenceReader owner, EvidenceReader.Request request) {}

    @Transactional(propagation = Propagation.NEVER)
    public EvidencePiece own(
            long workspaceId, UUID id, Piece piece, int index, @Nullable UUID problemId, boolean discussion) {
        return open(workspaceId, id, new Position(piece, index, problemId, discussion, null));
    }

    private record Position(
            Piece piece,
            int index,
            @Nullable UUID problemId,
            boolean discussion,
            @Nullable EvidenceCitationDTO expected) {}

    @Transactional(propagation = Propagation.NEVER)
    public EvidencePiece inline(
            long workspaceId, UUID id, Piece piece, int index, @Nullable UUID problemId, EvidenceCitationDTO expected) {
        return open(workspaceId, id, new Position(piece, index, problemId, false, expected));
    }

    private EvidencePiece open(long workspaceId, UUID id, Position position) {
        Supplier<@Nullable Selection> select = () -> select(workspaceId, id, position);
        Supplier<EvidencePiece> finish = snapshot.read(() -> {
            var selected = select.get();
            if (selected == null) return () -> UNAVAILABLE;
            if (selected.owner() instanceof EvidenceReader.Checked checked) {
                if (selected.request().citation() == null) return () -> UNAVAILABLE;
                return () -> checked.authorize(selected.request())
                        .map(read -> snapshot.read(() ->
                                access.isMember(workspaceId, selected.request().reader())
                                                && selected.equals(select.get())
                                        ? read.get()
                                        : UNAVAILABLE))
                        .orElse(UNAVAILABLE);
            }
            if (!(selected.owner() instanceof EvidenceReader.Local local)) return () -> UNAVAILABLE;
            var opened = local.read(selected.request());
            var answer = position.piece() == Piece.COMMENT ? comment(id, selected, opened) : opened;
            return () -> answer;
        });
        return finish.get();
    }

    private @Nullable Selection select(long workspaceId, UUID id, Position position) {
        var piece = position.piece();
        var index = position.index();
        var problemId = position.problemId();
        var discussion = position.discussion();
        long reader = developer.currentDeveloperIdElseThrow();
        var result = results.findShown(id, workspaceId).orElse(null);
        if (result == null
                || result.getWorkspaceId() != workspaceId
                || !Objects.equals(result.getDeveloperId(), reader)
                || result.isMigratedHistory()
                || index < 0
                || (piece == Piece.PROBLEM) != (problemId != null)
                || !authorization.permits(workspaceId, result, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
            return null;
        var item = items.find(workspaceId, result.getItemId()).orElse(null);
        var version = result.getItemVersion();
        if (item == null
                || item.workspaceId() != workspaceId
                || item.itemId() != result.getItemId()
                || item.kind().isCapturedWork()
                || !item.kind().value().equals(result.getItemKind())
                || version == null
                || version.isBlank()
                || version.length() > 1024) return null;
        var owners = readers.stream().filter(r -> r.supports(item.kind())).toList();
        if (owners.size() != 1) return null;
        var citation = citation(result, position);
        if (citation == null && ((piece != Piece.HEADER && piece != Piece.COMMENT) || index != 0 || discussion))
            return null;
        var capture =
                practices
                        .sourceCaptures(workspaceId, new UUID[] {result.getReviewId()}, new Long[] {item.itemId()})
                        .stream()
                        .filter(row -> row.practiceId() == result.getPracticeId())
                        .map(ResultSourceCapture::decision)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(null);
        return new Selection(
                result.getReviewId(),
                owners.getFirst(),
                new EvidenceReader.Request(
                        item,
                        reader,
                        version,
                        capture == null ? null : ResultFreshness.decidedAt(capture),
                        ResultFreshness.fingerprints(capture),
                        citation,
                        discussion));
    }

    private EvidencePiece comment(UUID id, Selection selected, EvidencePiece opened) {
        if (!(opened instanceof EvidencePiece.Header header)) return UNAVAILABLE;
        var request = selected.request();
        var item = request.item();
        var copy = feedback.summary(item.workspaceId(), request.reader(), selected.reviewId(), item.itemId(), id)
                .orElse(null);
        if (copy == null) return UNAVAILABLE;
        return new EvidencePiece.Comment(
                "COMMENT",
                header.source(),
                request.version(),
                copy.createdAt(),
                List.of("This preview omits the delivery footer. The comment on the work may have changed."),
                copy.text(),
                copy.sentAt());
    }

    private EvidenceReader.@Nullable Citation citation(Result result, Position position) {
        var piece = position.piece();
        var index = position.index();
        var problemId = position.problemId();
        var evidence = result.getEvidence();
        var example = result.getExample();
        JsonNode node = switch (piece) {
            case CITATION ->
                evidence == null ? null : evidence.path("citations").path(index);
            case QUESTION ->
                evidence == null
                        ? null
                        : evidence.path("openQuestions").path(index).path("citation");
            case EXAMPLE -> example == null || index != 0 ? null : example.path("citation");
            case PROBLEM ->
                problems.findByIdAndWorkspaceId(Objects.requireNonNull(problemId), result.getWorkspaceId())
                        .filter(p -> p.getResultId().equals(result.getId()))
                        .map(p -> p.getCitations().path(index))
                        .orElse(null);
            case HEADER, COMMENT -> null;
        };
        if (node == null
                || !CitationVerification.isVerified(
                        JsonNodeFactory.instance.arrayNode().add(node))) return null;
        try {
            // Older problems can contain entries that the presentation omitted. A position alone
            // cannot prove that the opened text belongs beside the displayed quotation.
            if (position.expected() != null
                    && !position.expected().equals(json.treeToValue(node, EvidenceCitationDTO.class))) return null;
            var c = json.treeToValue(node, EvidenceCitation.class);
            if (c == null
                    || c.sourceKind() == null
                    || c.path() == null
                    || c.path().length() > 1024
                    || c.quote() == null
                    || c.quote().isBlank()
                    || c.quote().length() > 4096
                    || EvidenceReader.plain(c.quote()).length() > 4096
                    || c.verification() == null) return null;
            return new EvidenceReader.Citation(
                    c.sourceKind(),
                    c.path(),
                    c.commit(),
                    c.side(),
                    c.startLine(),
                    c.endLine(),
                    c.quote(),
                    c.verification().itemSha256());
        } catch (JacksonException | IllegalArgumentException malformed) {
            return null;
        }
    }
}
