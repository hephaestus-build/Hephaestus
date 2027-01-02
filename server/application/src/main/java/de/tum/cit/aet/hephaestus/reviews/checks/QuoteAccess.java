package de.tum.cit.aet.hephaestus.reviews.checks;

import java.util.Collection;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** Which quoted work one reader may open in its tool now. Every other quote is shown without its words. */
@NamedInterface(name = "check", propagate = false)
public interface QuoteAccess {
    /** For a read that shows no quote. */
    QuoteAccess CLOSED = new QuoteAccess() {
        @Override
        public boolean mayOpen(@Nullable Long itemId) {
            return false;
        }

        @Override
        public boolean mayQuote(@Nullable Long itemId, @Nullable Long connectionId) {
            return false;
        }

        @Override
        public Map<Long, String> links(Collection<Long> items) {
            return Map.of();
        }
    };

    /** Whether the reader may open the work itself. Words of it ask {@link #mayQuote}. */
    boolean mayOpen(@Nullable Long itemId);

    /**
     * Whether the reader may see words of this item that this connection read. Another connection to the same tool, or a
     * connection that is gone, gives no right to them. Submitted work has no connection.
     */
    boolean mayQuote(@Nullable Long itemId, @Nullable Long connectionId);

    /** The address of each item in its tool, also of one that stays closed. An item without an address is absent. */
    Map<Long, String> links(Collection<Long> items);
}
