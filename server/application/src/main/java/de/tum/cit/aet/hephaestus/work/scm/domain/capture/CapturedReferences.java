package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Entry;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries.Kind;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * The rows that the capture actually included, recorded before it removes provider IDs from the text.
 * Recording during rendering also distinguishes two linked issues with the same number in different repositories.
 */
public final class CapturedReferences implements DiscussionEntries.Recording {
    private static final ScopedValue<CapturedReferences> CURRENT = ScopedValue.newInstance();
    private final Set<Long> repositories = new HashSet<>();
    private final Set<Entry> entries = new HashSet<>();

    @Override
    public <T> T during(Supplier<T> read) {
        return ScopedValue.where(CURRENT, this).call(read::get);
    }

    public static boolean recording() {
        return CURRENT.isBound();
    }

    public static void repository(long id) {
        if (CURRENT.isBound()) CURRENT.get().repositories.add(id);
    }

    public static void include(Kind kind, @Nullable Long id) {
        if (!CURRENT.isBound()) return;
        if (id == null)
            throw new ItemCaptureException(ItemCaptureCode.CAPTURE_FAILED, "The work has an entry without an ID.");
        CURRENT.get().entries.add(new Entry(kind, id));
    }

    @Override
    public Set<Entry> entries() {
        return Set.copyOf(entries);
    }

    @Override
    public Set<Long> repositories() {
        return Set.copyOf(repositories);
    }
}
