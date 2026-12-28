package de.tum.cit.aet.hephaestus.practices.catalog.dto;

import de.tum.cit.aet.hephaestus.practices.version.ClosedPracticeInput;
import de.tum.cit.aet.hephaestus.practices.version.Publication.Expectation;
import org.jspecify.annotations.Nullable;

public record ResetPracticeRequestDTO(
        @Nullable Expectation expectation, @Nullable String reason) implements ClosedPracticeInput {}
