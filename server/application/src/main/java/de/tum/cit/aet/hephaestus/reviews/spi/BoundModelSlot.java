package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.workflows.spi.ModelKind;
import org.jspecify.annotations.Nullable;

public record BoundModelSlot(
        String slot, ModelKind kind, @Nullable FrozenModel model) {}
