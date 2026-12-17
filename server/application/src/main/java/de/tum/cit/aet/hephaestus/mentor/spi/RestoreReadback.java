package de.tum.cit.aet.hephaestus.mentor.spi;

import org.jspecify.annotations.Nullable;

/**
 * The post that a restore check looks for on the effect's route. The check reads Slack by the delivery key that the
 * send wrote into the post's metadata (ADR 0151). For a retract, the key, the marker and the receipt are those of the
 * original post that the retract removes, and the post being absent means that the retract is done.
 *
 * @param key the delivery key that the post carries
 * @param marker the effect's marker, which no transport reads
 * @param providerRef the original's receipt when it was delivered; null for every effect but a retract
 */
public record RestoreReadback(
        EffectKind kind,
        Route route,
        String key,
        String marker,
        @Nullable String providerRef) {}
