package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import io.swagger.v3.oas.annotations.media.Schema;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** One thing that Hephaestus holds at a provider, independent of what its connection holds later (ADR 0101). */
public record ProviderResource(
        IntegrationKind kind,
        String origin,
        ResourceType type,
        String parentId,
        String resourceId,
        @Nullable String ownershipHash) {
    public ProviderResource {
        origin = ScmOrigin.of(origin)
                .orElseThrow(() -> new IllegalArgumentException("A provider resource requires an origin"));
        if (parentId.contains("\n") || resourceId.contains("\n"))
            throw new IllegalArgumentException("A provider identity cannot contain a line separator");
    }

    public String identity() {
        return fingerprint(kind.name() + "\n" + origin + "\n" + type.name() + "\n" + parentId + "\n" + resourceId);
    }

    public static String fingerprint(String value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", impossible);
        }
    }

    @Schema(name = "ProviderResourceAdapterResourceType") // The name in the published API.
    public enum ResourceType {
        INSTALLATION,
        GROUP_HOOK,
        /** A webhook on one project. Its parent names that project. */
        PROJECT_HOOK,
        BOT_TOKEN,
        BOT_USER,
        SUBSCRIPTION,
        REGISTRATION;

        /** What a webhook of this type is attached to, or empty for a resource that is no webhook. */
        public Optional<WebhookSet.Target> hookTarget() {
            return switch (this) {
                case GROUP_HOOK -> Optional.of(WebhookSet.Target.GROUP);
                case PROJECT_HOOK -> Optional.of(WebhookSet.Target.PROJECT);
                case SUBSCRIPTION -> Optional.of(WebhookSet.Target.SUBSCRIPTION);
                case INSTALLATION, BOT_TOKEN, BOT_USER, REGISTRATION -> Optional.empty();
            };
        }
    }
}
