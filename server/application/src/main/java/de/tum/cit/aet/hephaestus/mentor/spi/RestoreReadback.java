package de.tum.cit.aet.hephaestus.mentor.spi;

import org.jspecify.annotations.Nullable;

/**
 * The post that a restore check looks for on the effect's route. The check reads Slack by the delivery key that the
 * send wrote into the post's metadata (ADR 0151). For a retract, the key and receipt belong to the original post.
 * The retract is done when the post is absent.
 *
 * @param key the delivery key that the post carries
 * @param providerRef the original post's receipt for a retract of a delivered post, otherwise null
 */
public record RestoreReadback(
        EffectKind kind, Route route, String key, @Nullable String providerRef) {}
