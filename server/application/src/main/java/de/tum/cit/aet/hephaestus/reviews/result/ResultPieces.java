package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.result.OpenEvidence.Piece;
import de.tum.cit.aet.hephaestus.reviews.result.dto.EvidenceCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.OpenQuestionDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.result.dto.ResultExampleDTO;
import de.tum.cit.aet.hephaestus.work.spi.EvidencePiece;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** Resolve only citations on the developer's returned result, outside the result read transaction. */
@RequiredArgsConstructor
final class ResultPieces {
    private final OpenEvidence evidence;
    private final long workspaceId;
    private final UUID resultId;
    private final Map<EvidenceCitationDTO, EvidencePiece> opened = new HashMap<>();

    ResultDetailDTO open(ResultDetailDTO original) {
        if (original.itemVersion() == null) return original;
        var result = original;
        var body = result.evidence();
        if (body != null) {
            var questions = new ArrayList<OpenQuestionDTO>();
            for (var question : body.openQuestions()) {
                var citation = question.citation();
                questions.add(
                        citation == null
                                ? question
                                : new OpenQuestionDTO(
                                        question.openQuestion(),
                                        question.wouldSettleIt(),
                                        open(citation, Piece.QUESTION, questions.size(), null)));
            }
            result = result.withEvidence(new ResultEvidenceDTO(
                    citations(body.citations(), Piece.CITATION, null),
                    body.search(),
                    body.inapplicability(),
                    questions));
        }
        var example = result.example();
        if (example != null)
            result = result.withExample(
                    new ResultExampleDTO(open(example.citation(), Piece.EXAMPLE, 0, null), example.note()));
        return result.withProblems(result.problems().stream()
                .map(problem -> problem.withCitations(citations(problem.citations(), Piece.PROBLEM, problem.id())))
                .toList());
    }

    private List<EvidenceCitationDTO> citations(List<EvidenceCitationDTO> rows, Piece piece, @Nullable UUID problemId) {
        var result = new ArrayList<EvidenceCitationDTO>();
        for (var row : rows) result.add(open(row, piece, result.size(), problemId));
        return List.copyOf(result);
    }

    private EvidenceCitationDTO open(EvidenceCitationDTO row, Piece piece, int index, @Nullable UUID problemId) {
        if (row.verification() == null) return row;
        var answer = opened.computeIfAbsent(
                row, ignored -> evidence.inline(workspaceId, resultId, piece, index, problemId, row));
        return answer instanceof EvidencePiece.Unavailable ? row : row.withPiece(answer);
    }
}
