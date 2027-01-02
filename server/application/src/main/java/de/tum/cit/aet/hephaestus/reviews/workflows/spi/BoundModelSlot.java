package de.tum.cit.aet.hephaestus.reviews.workflows.spi;

import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import org.jspecify.annotations.Nullable;

public record BoundModelSlot(
        String slot, ModelKind kind, @Nullable FrozenModel model) {}
