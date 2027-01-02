package de.tum.cit.aet.hephaestus.ai.budgets.runtime;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * The answer to the dispatch of one model call. With the state {@code send} it carries where the request goes and the
 * key of the provider. It goes only into the response to the runtime: nothing stores it or logs it. It is no JSON tree,
 * because the text of a tree shows every value.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModelPermission(
        String state,
        @Nullable String url,
        @Nullable String model,
        @Nullable Key key) {
    static final ModelPermission RECONCILE = new ModelPermission("reconcile", null, null, null);

    /** @param header the name of the header that carries the key */
    public record Key(String header, String value) {
        @Override
        public String toString() {
            return "Key[header=" + header + ", value=***]";
        }
    }
}
