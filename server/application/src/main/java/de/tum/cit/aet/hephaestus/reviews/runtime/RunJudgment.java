package de.tum.cit.aet.hephaestus.reviews.runtime;

import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultExample;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.spi.StateBasis;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import tools.jackson.databind.JsonNode;

record RunJudgment(Map<String, PinnedSources.Entry> sources) {
    static List<String> required(PinnedPractice practice) {
        return practice.reads().stream()
                .filter(r -> r.need() != ReadNeed.OPTIONAL)
                .map(r -> switch (r.source().value()) {
                    case "scm.pull-request.diff" -> "change";
                    case "scm.pull-request.comments",
                            "scm.issue.comments",
                            "slack.conversation.thread",
                            "scm.general-review-comments",
                            "scm.inline-review-comments" -> "discussion";
                    case "scm.review-threads", "scm.review-decision-bodies" -> "decisions";
                    case "scm.linked-work-items" -> "issues";
                    case "scm.pull-request.commits" -> "commits";
                    case "scm.repository.tree", "scm.file" -> "repository";
                    case "scm.pull-request.checks" -> "tests";
                    case "outline.document" -> "document";
                    default -> "record";
                })
                .distinct()
                .toList();
    }

    static boolean covered(ReviewAssignmentSnapshot assignment, JsonNode body) {
        var complete = body.path("coverage")
                .valueStream()
                .flatMap(c -> c.path("receipts").valueStream())
                .filter(r -> r.path("status").asString("").equals("complete") && !r.has("cursor"))
                .map(r -> r.path("scope").asString(""))
                .toList();
        return complete.containsAll(required(assignment.practice()));
    }

    ResultCandidate candidate(ReviewTarget target, ReviewAssignmentSnapshot assignment, JsonNode judgment) {
        var outcome = ResultOutcome.valueOf(text(judgment, "outcome"));
        var summary = text(judgment, "summary");
        var citations = new ArrayList<EvidenceCitation>();
        var problems = new ArrayList<ProblemCandidate>();
        var explanation = new StringJoiner("\n");
        for (var claim : judgment.path(outcome == ResultOutcome.NOT_MET ? "problems" : "evidence")) {
            var quotes = claim.path("quotes").valueStream().map(this::citation).toList();
            citations.addAll(quotes);
            String statement = text(claim, "statement");
            explanation.add(statement);
            if (outcome == ResultOutcome.NOT_MET) {
                String why = claim.path("why").asString(statement);
                problems.add(new ProblemCandidate(
                        problems.size(),
                        null,
                        Severity.valueOf(text(claim, "severity")),
                        statement,
                        why,
                        quotes,
                        new StateBasis(why),
                        null));
            }
        }
        require(explanation.length() <= 10000, "invalid");
        var questions = outcome == ResultOutcome.COULD_NOT_DETERMINE
                ? List.of(
                        new OpenQuestion(text(judgment, "question"), text(judgment, "settledBy"), citations.getFirst()))
                : List.<OpenQuestion>of();
        return new ResultCandidate(
                target.getPracticeId(),
                target.getPracticeVersionId(),
                target.getItemId(),
                assignment.version().value(),
                target.getPerson(),
                outcome,
                summary,
                explanation.toString(),
                new ResultEvidence(citations, null, null, questions),
                judgment.has("example") ? new ResultExample(citation(judgment.path("example")), summary) : null,
                null,
                problems);
    }

    private EvidenceCitation citation(JsonNode quote) {
        var entry = sources.get(text(quote, "source"));
        if (entry == null || !entry.revision().equals(text(quote, "revision")))
            throw new IllegalArgumentException("stale");
        var value = entry.original(
                RuntimeProtocol.positive(quote, "from"), RuntimeProtocol.positive(quote, "to"), text(quote, "quote"));
        var proof = new CitationProof(
                CitationVerificationStatus.VERIFIED,
                CanonicalDigest.sha256Hex(entry.text()),
                CanonicalDigest.sha256Hex(value));
        return new EvidenceCitation(
                entry.kind(),
                entry.path(),
                entry.path(),
                entry.side(),
                entry.revision(),
                quote.path("from").intValue(),
                quote.path("to").intValue(),
                value,
                proof,
                null);
    }
}
