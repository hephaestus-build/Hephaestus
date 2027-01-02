package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidence;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckExample;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.InapplicabilityWarrant;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.StateBasis;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.SearchWarrant;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/** @param captured whether a text that an earlier review quoted is still in the work that the run could read */
record RunJudgment(
        Map<String, PinnedSources.Entry> sources,
        AccountIdentityQuery accounts,
        RunSections sections,
        CapturedTextProbe captured,
        List<Set<UUID>> findings,
        PinnedEvidence.Reads reads) {
    /**
     * The sections that the practice needs and that no step read to their end. This holds for each workflow, also one
     * written for the practice: a practice that does not need a section says so in its own definition.
     */
    List<String> unread(ReviewAssignmentSnapshot assignment, JsonNode body) {
        var complete = body.path("coverage")
                .valueStream()
                .flatMap(c -> c.path("receipts").valueStream())
                .filter(RunJudgment::openedWholePart)
                .map(r -> r.path("scope").asString(""))
                .collect(Collectors.toSet());
        return sections.required(assignment.practice()).stream()
                .filter(section -> !complete.contains(section))
                .toList();
    }

    // Replay verifies the cursor chain. A follow covers its outgoing relation, never the source part.
    private static boolean openedWholePart(JsonNode receipt) {
        var query = receipt.path("query");
        var work = receipt.at("/pin/work");
        return "complete".equals(receipt.path("status").asString(""))
                && !receipt.has("cursor")
                && switch (query.path("op").asString("")) {
                    // A field, a location or a picture is not the whole part.
                    case "open" ->
                        receipt.path("scope").equals(query.path("partType"))
                                && !query.has("field")
                                && !query.has("location")
                                && !query.has("as");
                    // Replay also checks that the caller opened every part of an unfiltered listing.
                    case "search" ->
                        "".equals(query.path("text").asString(null))
                                && receipt.path("scope").equals(query.path("partType"));
                    case "follow" ->
                        query.path("relation").isString()
                                && receipt.path("scope").equals(query.path("relation"))
                                && !query.path("incoming").asBoolean(false);
                    default -> false;
                }
                && work.isString()
                && work.equals(query.path("item"))
                && !query.has("partKey");
    }

    private static String readerText(JsonNode node, String key) {
        return CredentialForm.withoutValues(text(node, key).strip());
    }

    CheckCandidate candidate(ReviewTarget target, ReviewAssignmentSnapshot assignment, JsonNode judgment) {
        var outcome = CheckOutcome.valueOf(text(judgment, "outcome"));
        var summary = readerText(judgment, "summary");
        var missing = new StringJoiner(", ");
        var scopes = new StringJoiner(", ");
        var consulted = new LinkedHashSet<SourceKind>();
        var citations = new ArrayList<EvidenceCitation>();
        var problems = new ArrayList<ProblemCandidate>();
        var explanation = new StringJoiner("\n");
        for (var claim : judgment.path(outcome == CheckOutcome.NOT_MET ? "findings" : "evidence")) {
            var quotes = claim.path("quotes").valueStream().map(this::citation).toList();
            citations.addAll(quotes);
            String statement = readerText(claim, "statement");
            SearchWarrant search = null;
            if (text(claim, "kind").equals("missing")) {
                String expected = readerText(claim, "expected");
                String section = readerText(claim, "scope");
                var kinds = assignment.practice().reads().stream()
                        .map(PinnedPractice.Read::source)
                        .filter(kind -> sections.holds(kind, section))
                        .distinct()
                        .toList();
                search = new SearchWarrant(kinds, expected, section, null);
                consulted.addAll(kinds);
                missing.add(expected);
                scopes.add(section);
            }
            explanation.add(statement);
            if (outcome == CheckOutcome.NOT_MET) {
                String why = claim.has("why") ? readerText(claim, "why") : statement;
                problems.add(new ProblemCandidate(
                        problems.size(),
                        claim.has("key") ? text(claim, "key") : null,
                        Severity.valueOf(text(claim, "severity")),
                        statement,
                        why,
                        quotes,
                        new StateBasis(why, search),
                        claim.has("nextStep") ? readerText(claim, "nextStep") : null,
                        // Admission refuses a problem that this item does not have for the practice and the subject.
                        claim.has("known") ? UUID.fromString(text(claim, "known")) : null));
            }
        }
        var questions = outcome == CheckOutcome.COULD_NOT_DETERMINE
                ? List.of(new OpenQuestion(
                        readerText(judgment, "question"), readerText(judgment, "settledBy"), citations.getFirst()))
                : List.<OpenQuestion>of();
        return new CheckCandidate(
                target.getPracticeId(),
                target.getPracticeVersionId(),
                target.getItemId(),
                assignment.version().value(),
                new About(target.getPerson(), target.getPerson() == null ? null : target.getRole()),
                outcome,
                summary,
                explanation.toString(),
                new CheckEvidence(
                        citations,
                        missing.length() == 0
                                ? null
                                : new SearchWarrant(
                                        List.copyOf(consulted), missing.toString(), scopes.toString(), null),
                        outcome == CheckOutcome.DOES_NOT_APPLY
                                ? new InapplicabilityWarrant(
                                        List.of(), "The practice applies", explanation.toString(), null)
                                : null,
                        questions),
                judgment.has("example") ? new CheckExample(citation(judgment.path("example")), summary) : null,
                null,
                problems);
    }

    private EvidenceCitation citation(JsonNode quote) {
        return new RunQuotes(sources, accounts).citation(quote);
    }
}
