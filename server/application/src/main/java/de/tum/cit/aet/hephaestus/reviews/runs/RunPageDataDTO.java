package de.tum.cit.aet.hephaestus.reviews.runs;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

public record RunPageDataDTO(
        String availability, boolean canStop, @Nullable JsonNode graph) {}
