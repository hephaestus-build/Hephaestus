package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import de.tum.cit.aet.hephaestus.agentruns.practices.spi.ModelKind;
import org.jspecify.annotations.Nullable;

public record BoundModelSlot(
        String slot, ModelKind kind, @Nullable FrozenModel model) {}
