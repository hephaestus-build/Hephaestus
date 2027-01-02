package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.CheckDetailDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.CheckEvidenceDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.CheckExampleDTO;
import de.tum.cit.aet.hephaestus.reviews.evidence.dto.EvidenceCitationDTO;
import de.tum.cit.aet.hephaestus.reviews.evidence.dto.OpenQuestionDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.OpenEvidence.Piece;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** Resolve only citations on the developer's returned check, outside the check read transaction. */
@RequiredArgsConstructor
final class CheckPieces {
    private final OpenEvidence evidence;
    private final long workspaceId;
    private final UUID checkId;
    private final Map<EvidenceCitationDTO, EvidencePiece> opened = new HashMap<>();

    CheckDetailDTO open(CheckDetailDTO original) {
        if (original.itemVersion() == null) return original;
        var check = original;
        var body = check.evidence();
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
            check = check.withEvidence(new CheckEvidenceDTO(
                    citations(body.citations(), Piece.CITATION, null),
                    body.search(),
                    body.inapplicability(),
                    questions));
        }
        var example = check.example();
        if (example != null)
            check = check.withExample(
                    new CheckExampleDTO(open(example.citation(), Piece.EXAMPLE, 0, null), example.note()));
        return check.withProblems(check.problems().stream()
                .map(problem -> problem.withCitations(citations(problem.citations(), Piece.PROBLEM, problem.id())))
                .toList());
    }

    private List<EvidenceCitationDTO> citations(List<EvidenceCitationDTO> rows, Piece piece, @Nullable UUID problemId) {
        var check = new ArrayList<EvidenceCitationDTO>();
        for (var row : rows) check.add(open(row, piece, check.size(), problemId));
        return List.copyOf(check);
    }

    private EvidenceCitationDTO open(EvidenceCitationDTO row, Piece piece, int index, @Nullable UUID problemId) {
        if (row.verification() == null) return row;
        var answer = opened.computeIfAbsent(
                row, ignored -> evidence.inline(workspaceId, checkId, piece, index, problemId, row));
        return answer instanceof EvidencePiece.Unavailable ? row : row.withPiece(answer);
    }
}
