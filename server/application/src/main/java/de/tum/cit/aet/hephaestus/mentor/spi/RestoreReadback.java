package de.tum.cit.aet.hephaestus.mentor.spi;

import org.jspecify.annotations.Nullable;

/**
 * The post that a restore check looks for on the effect's route. For a retract, the marker and the receipt are those of
 * the original post that the retract removes, and the post being absent means that the retract is done.
 *
 * @param providerRef the original's receipt when it was delivered; null for every effect but a retract
 */
public record RestoreReadback(
        EffectKind kind,
        Route route,
        String marker,
        @Nullable String providerRef) {}
