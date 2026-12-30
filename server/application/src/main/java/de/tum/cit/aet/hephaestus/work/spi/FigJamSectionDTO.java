package de.tum.cit.aet.hephaestus.work.spi;

import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record FigJamSectionDTO(
        @Nullable String title, @NonNull List<String> notes) {}
