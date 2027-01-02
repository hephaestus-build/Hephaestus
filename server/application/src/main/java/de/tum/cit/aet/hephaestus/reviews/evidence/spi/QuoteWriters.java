package de.tum.cit.aet.hephaestus.reviews.evidence.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import java.util.List;

/**
 * Whose words a quote has. An erasure finds the quote by a key or by an account, because a person can link a tool
 * account after the review and unlink it before the erasure.
 *
 * @param keys the {@link SourceDependencies#writer key} of each writer
 * @param accounts the account of each writer who had one when the review read the source
 */
public record QuoteWriters(List<String> keys, List<Long> accounts) {
    public QuoteWriters {
        keys = List.copyOf(keys);
        accounts = List.copyOf(accounts);
    }
}
