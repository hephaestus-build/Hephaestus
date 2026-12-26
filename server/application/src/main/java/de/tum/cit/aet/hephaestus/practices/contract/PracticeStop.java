package de.tum.cit.aet.hephaestus.practices.contract;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record PracticeStop(long id, @Nullable Instant stoppedAt) {}
