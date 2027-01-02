package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** A repeated review between pages can hide a missing decision even when the row count matches. */
public final class ReviewRead {
    private final Instant started;
    private final Set<String> ids = new HashSet<>();
    private @Nullable Integer expected;
    private boolean valid = true;
    private boolean finished;

    public ReviewRead(Instant started) {
        this.started = started;
    }

    public void page(@Nullable Integer count) {
        if (count == null || (expected != null && !expected.equals(count))) valid = false;
        expected = count;
    }

    public void stored(@Nullable String id, boolean stored) {
        if (!stored || id == null || id.isBlank() || !ids.add(id)) valid = false;
    }

    public void finish() {
        finished = true;
    }

    public @Nullable Instant wholeAt() {
        return finished && valid && expected != null && ids.size() == expected ? started : null;
    }
}
