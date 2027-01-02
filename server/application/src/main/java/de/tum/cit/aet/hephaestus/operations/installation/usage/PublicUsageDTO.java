package de.tum.cit.aet.hephaestus.operations.installation.usage;

import org.jspecify.annotations.Nullable;

/** The totals of the whole installation today. {@code figures} is absent while fewer than 5 developers had work reviewed. */
public record PublicUsageDTO(@Nullable PublicUsageFiguresDTO figures) {}
