package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidence;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.findings.CheckProofMapper;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** What a person's own checks rest on, for their conversation, without the quotes that they cannot open now. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class QuotedEvidence {
    private final CheckRepository checks;
    private final CheckProofMapper proofs;
    private final JsonMapper json;

    record Shown(JsonNode evidence, @Nullable JsonNode example) {}

    /** By check id. Only a check about the reader is in it. */
    Map<UUID, Shown> of(long workspaceId, long reader, Collection<UUID> ids, QuoteAccess access) {
        var own = checks.findShownIn(workspaceId, ids).stream()
                .filter(check -> CheckRule.isAbout(check, reader))
                .toList();
        var shown = new HashMap<UUID, Shown>();
        proofs.quotes(workspaceId, own).forEach((id, quotes) -> shown.put(id, shown(quotes, access)));
        return shown;
    }

    private Shown shown(CheckProofMapper.Quotes quotes, QuoteAccess access) {
        var all = quotes.evidence();
        var citations = all.citations().stream()
                .filter(quote -> access.mayOpen(quote.itemId()))
                .toList();
        var questions = all.openQuestions().stream()
                .map(question -> new OpenQuestion(
                        question.openQuestion(), question.wouldSettleIt(), open(question.citation(), access)))
                .toList();
        var example = quotes.example();
        boolean exampleOpen =
                example != null && access.mayOpen(example.citation().itemId());
        long hidden = all.citations().size()
                - citations.size()
                + all.openQuestions().stream()
                        .filter(question -> question.citation() != null)
                        .count()
                - questions.stream()
                        .filter(question -> question.citation() != null)
                        .count()
                + (example == null || exampleOpen ? 0 : 1);
        ObjectNode evidence =
                json.valueToTree(new CheckEvidence(citations, all.search(), all.inapplicability(), questions));
        if (hidden > 0) evidence.put("hiddenQuotes", hidden);
        return new Shown(evidence, exampleOpen ? json.valueToTree(example) : null);
    }

    private static @Nullable EvidenceCitation open(@Nullable EvidenceCitation quote, QuoteAccess access) {
        return quote != null && access.mayOpen(quote.itemId()) ? quote : null;
    }
}
