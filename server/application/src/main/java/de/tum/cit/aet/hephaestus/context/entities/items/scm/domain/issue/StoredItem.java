package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** What a comparison with a list of the provider needs of a stored issue or pull request. */
public record StoredItem(
        int number, long nativeId, @Nullable Instant deletedAt, boolean confidential) {}
