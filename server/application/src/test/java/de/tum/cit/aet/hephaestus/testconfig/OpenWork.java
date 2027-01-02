package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import java.util.Collection;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** A reader who may open all work, for a read whose test is not about access. */
public record OpenWork() implements QuoteAccess {
    public static final QuoteAccess ALL = new OpenWork();

    @Override
    public boolean mayOpen(@Nullable Long itemId) {
        return true;
    }

    @Override
    public boolean mayQuote(@Nullable Long itemId, @Nullable Long connectionId) {
        return true;
    }

    @Override
    public Map<Long, String> links(Collection<Long> items) {
        return Map.of();
    }
}
