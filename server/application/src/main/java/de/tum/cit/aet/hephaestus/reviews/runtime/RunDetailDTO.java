package de.tum.cit.aet.hephaestus.reviews.runtime;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The original stored text, or the reason it can no longer be opened. */
public record RunDetailDTO(@NonNull String state, @Nullable String value) {}
