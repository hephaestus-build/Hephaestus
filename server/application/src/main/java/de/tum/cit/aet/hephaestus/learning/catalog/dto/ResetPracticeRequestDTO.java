package de.tum.cit.aet.hephaestus.learning.catalog.dto;

import de.tum.cit.aet.hephaestus.learning.version.Publication.Expectation;
import de.tum.cit.aet.hephaestus.platform.web.ClosedPracticeInput;
import org.jspecify.annotations.Nullable;

public record ResetPracticeRequestDTO(
        @Nullable Expectation expectation, @Nullable String reason) implements ClosedPracticeInput {}
