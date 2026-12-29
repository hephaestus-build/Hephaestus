package de.tum.cit.aet.hephaestus.reviews.result;

import static de.tum.cit.aet.hephaestus.work.spi.EvidencePieceDTO.UNAVAILABLE;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.admission.CitationVerification;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePieceDTO;
import de.tum.cit.aet.hephaestus.work.spi.EvidenceReader;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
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
    private final ResultRepository results;
    private final ProblemRepository problems;
    private final EvidenceAuthorization authorization;
    private final ProductItemQuery items;
    private final ReviewPracticeRepository practices;
    private final List<EvidenceReader> readers;
    private final JsonMapper json;
    private final ResultComment feedback;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public EvidencePieceDTO own(
            long workspaceId, UUID id, Piece piece, int index, @Nullable UUID problemId, boolean discussion) {
        long reader = developer.currentDeveloperIdElseThrow();
        var result = results.findShown(id, workspaceId).orElse(null);
        if (result == null
                || result.getWorkspaceId() != workspaceId
                || !Objects.equals(result.getDeveloperId(), reader)
                || result.isMigratedHistory()
                || index < 0
                || (piece == Piece.PROBLEM) != (problemId != null)
                || !authorization.permits(workspaceId, result, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
            return UNAVAILABLE;
        var item = items.find(workspaceId, result.getItemId()).orElse(null);
        var version = result.getItemVersion();
        if (item == null
                || item.workspaceId() != workspaceId
                || item.itemId() != result.getItemId()
                || item.kind().isCapturedWork()
                || !item.kind().value().equals(result.getItemKind())
                || version == null
                || version.isBlank()
                || version.length() > 1024) return UNAVAILABLE;
        var owners = readers.stream().filter(r -> r.supports(item.kind())).toList();
        if (owners.size() != 1) return UNAVAILABLE;
        var citation = citation(result, piece, index, problemId);
        if (citation == null && ((piece != Piece.HEADER && piece != Piece.COMMENT) || index != 0 || discussion))
            return UNAVAILABLE;
        var capture =
                practices
                        .sourceCaptures(workspaceId, new UUID[] {result.getReviewId()}, new Long[] {item.itemId()})
                        .stream()
                        .filter(row -> row.practiceId() == result.getPracticeId())
                        .map(ResultSourceCapture::decision)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(null);
        var opened = owners.getFirst()
                .read(new EvidenceReader.Request(
                        item,
                        reader,
                        version,
                        capture == null ? null : ResultFreshness.decidedAt(capture),
                        ResultFreshness.fingerprints(capture),
                        citation,
                        discussion));
        if (piece != Piece.COMMENT) return opened;
        if (!(opened instanceof EvidencePieceDTO.Header header)) return UNAVAILABLE;
        var copy = feedback.summary(workspaceId, reader, result.getReviewId(), item.itemId(), id)
                .orElse(null);
        if (copy == null) return UNAVAILABLE;
        return new EvidencePieceDTO.Comment(
                "COMMENT",
                header.source(),
                version,
                copy.createdAt(),
                List.of("This preview omits the delivery footer. The comment on the work may have changed."),
                copy.text(),
                copy.sentAt());
    }

    private EvidenceReader.@Nullable Citation citation(
            Result result, Piece piece, int index, @Nullable UUID problemId) {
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
