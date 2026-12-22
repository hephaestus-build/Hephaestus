package de.tum.cit.aet.hephaestus.connections.webhook;

import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import org.springframework.modulith.NamedInterface;

/** The address that an Outline subscription posts to. Its URL proves that a subscription belongs to this server. */
@NamedInterface(name = "api", propagate = false)
public record OutlineDeliveryUrl(String value) {
    public static final String PATH = "/webhooks/outline/{keyId}/{routeId}";

    /** @param route the stored route, {@code <keyId>/<routeId>} */
    public static OutlineDeliveryUrl of(PublicApiUrls urls, String route) {
        int separator = route.indexOf('/');
        return new OutlineDeliveryUrl(
                urls.originUri(PATH, route.substring(0, separator), route.substring(separator + 1))
                        .toString());
    }
}
