package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;

/** The address that an Outline subscription posts to. Its URL proves that a subscription belongs to this server. */
public record OutlineWebhookUrl(String value) {
    public static final String PATH = "/webhooks/outline/{keyId}/{routeId}";

    /** @param route the stored route, {@code <keyId>/<routeId>} */
    public static OutlineWebhookUrl of(PublicApiUrls urls, String route) {
        int separator = route.indexOf('/');
        return new OutlineWebhookUrl(urls.originUri(PATH, route.substring(0, separator), route.substring(separator + 1))
                .toString());
    }
}
