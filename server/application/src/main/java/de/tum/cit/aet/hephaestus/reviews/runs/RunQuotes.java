package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.QuoteWriters;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** The quotes of a run as citations, with the exact text of their source. */
record RunQuotes(Map<String, PinnedSources.Entry> sources, AccountIdentityQuery accounts) {
    EvidenceCitation citation(JsonNode quote) {
        var entry = sources.get(text(quote, "source"));
        if (entry == null || !entry.revision().equals(text(quote, "revision")))
            throw new IllegalArgumentException("stale");
        int from = RuntimeProtocol.positive(quote, "from");
        int to = RuntimeProtocol.positive(quote, "to");
        var value = entry.original(from, to, text(quote, "quote"));
        var lines = QuotedLines.of(entry, from, to);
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
                lines.from(),
                lines.to(),
                value,
                proof,
                null,
                null,
                null,
                null,
                null,
                writers(entry.writers()));
    }

    /** How many characters around a quote are kept, so that it is found again in other text. */
    private static final int AROUND = 32;

    record Around(@Nullable String before, @Nullable String after) {}

    /** The characters before and after the exact words {@code value} of the quote in its source. */
    Around around(JsonNode quote, String value) {
        var text = Objects.requireNonNull(sources.get(text(quote, "source"))).text();
        int line = 0;
        for (int n = RuntimeProtocol.positive(quote, "from"); n > 1; n--) line = text.indexOf('\n', line) + 1;
        int at = text.indexOf(value, line);
        int end = at + value.length();
        int from = Math.max(0, at - AROUND);
        int to = Math.min(text.length(), end + AROUND);
        // A character of two units stays whole.
        if (from < at && Character.isLowSurrogate(text.charAt(from))) from++;
        if (to > end && Character.isHighSurrogate(text.charAt(to - 1))) to--;
        return new Around(from == at ? null : text.substring(from, at), to == end ? null : text.substring(end, to));
    }

    /** The account that holds the link, also a disabled one: an unlinked person is still the writer. */
    private @Nullable QuoteWriters writers(List<PersonIdentity> writers) {
        if (writers.isEmpty()) return null;
        return new QuoteWriters(
                writers.stream().map(SourceDependencies::writer).toList(),
                writers.stream()
                        .flatMap(
                                writer -> accounts
                                        .resolveHolderAccountId(
                                                writer.serverId(), writer.subject(), writer.providerTeamId())
                                        .stream())
                        .distinct()
                        .toList());
    }
}
