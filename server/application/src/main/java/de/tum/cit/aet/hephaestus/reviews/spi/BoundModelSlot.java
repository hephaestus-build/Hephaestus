package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import org.jspecify.annotations.Nullable;

public record BoundModelSlot(
        String slot, ModelKind kind, @Nullable FrozenModel model) {}
