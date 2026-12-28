package de.tum.cit.aet.hephaestus.work.scm.domain.common;

import org.jspecify.annotations.Nullable;

public record CommentRead(@Nullable String head, boolean publicNote) {}
