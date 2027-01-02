package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** What a comparison with a list of GitHub needs of a stored issue or pull request. */
public record StoredItem(int number, @Nullable Instant deletedAt) {}
