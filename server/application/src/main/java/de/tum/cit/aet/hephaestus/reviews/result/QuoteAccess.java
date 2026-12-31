package de.tum.cit.aet.hephaestus.reviews.result;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** Which quoted work one reader may open in its tool now. Every other quote is shown without its words. */
@NamedInterface(name = "result", propagate = false)
public interface QuoteAccess {
    /** For a read that shows no quote. */
    QuoteAccess CLOSED = new QuoteAccess() {
        @Override
        public boolean mayOpen(@Nullable Long itemId) {
            return false;
        }

        @Override
        public @Nullable String link(@Nullable Long itemId) {
            return null;
        }
    };

    /** False for a quote that names no item: nobody can say who may open it. */
    boolean mayOpen(@Nullable Long itemId);

    /** The address of a quoted item in its tool, for a quote that stays closed. */
    @Nullable
    String link(@Nullable Long itemId);
}
