package de.tum.cit.aet.hephaestus.reviews.workflows.spi;

import java.util.List;
import org.jspecify.annotations.Nullable;

public record ReviewMethod(
        int epoch,
        String modelDigest,
        List<BoundModelSlot> models,
        @Nullable String engineBuild) {
    public ReviewMethod(int epoch, String modelDigest, List<BoundModelSlot> models) {
        this(epoch, modelDigest, models, null);
    }

    public ReviewMethod {
        models = List.copyOf(models);
    }
}
