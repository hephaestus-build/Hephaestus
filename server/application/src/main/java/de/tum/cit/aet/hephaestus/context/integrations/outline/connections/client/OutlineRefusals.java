package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client;

import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

final class OutlineRefusals {
    private OutlineRefusals() {}

    /** Only Outline's own answer counts: a proxy can also answer 404, and an absence clears documents. */
    static boolean isNotFound(OutlineApiException e) {
        return e.getCause() instanceof WebClientResponseException wire
                && wire.getStatusCode().value() == 404
                && wire.getResponseBodyAsString().contains("\"not_found\"");
    }

    /**
     * Outline answers 401 for a key that is revoked, expired or unknown, and 403 with {@code user_suspended} for each call
     * of a suspended user. Any other 403 is about the one method or document.
     */
    static boolean refusesKey(WebClientResponseException e) {
        return switch (e.getStatusCode().value()) {
            case 401 -> true;
            case 403 -> e.getResponseBodyAsString().contains("\"user_suspended\"");
            default -> false;
        };
    }

    /** Outline answers 403 both for an out-of-scope token and for a call the key's user may not make. */
    static boolean isForbidden(OutlineApiException e) {
        return (e.getCause() instanceof WebClientResponseException wire
                && wire.getStatusCode().value() == 403);
    }

    /**
     * Outline's own 403 about the one document or collection, and not about the key or from a proxy. Older versions of
     * Outline name it {@code permission_required}. From Outline 1.8, a key without the scope for the method also
     * gets {@code authorization_error}, and only the message tells the two apart.
     */
    static boolean hides(OutlineApiException e) {
        if (!isForbidden(e) || !(e.getCause() instanceof WebClientResponseException wire)) return false;
        String body = wire.getResponseBodyAsString();
        return (body.contains("\"authorization_error\"") || body.contains("\"permission_required\""))
                && !body.contains("does not have access to this resource");
    }
}
