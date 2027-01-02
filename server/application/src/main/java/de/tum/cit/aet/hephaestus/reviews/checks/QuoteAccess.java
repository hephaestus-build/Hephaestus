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
        public Map<Long, String> links(Collection<Long> items) {
            return Map.of();
        }
    };

    /** False for a quote that names no item: nobody can say who may open it. */
    boolean mayOpen(@Nullable Long itemId);

    /** The address of each item in its tool, also of one that stays closed. An item without an address is absent. */
    Map<Long, String> links(Collection<Long> items);
}
