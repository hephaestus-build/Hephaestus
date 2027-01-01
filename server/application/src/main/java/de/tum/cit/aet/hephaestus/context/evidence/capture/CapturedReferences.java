package de.tum.cit.aet.hephaestus.context.evidence.capture;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries.Entry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries.Kind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * The rows that the capture actually included, recorded before it removes provider IDs from the text.
 * Recording during rendering also distinguishes two linked issues with the same number in different repositories.
 */
public final class CapturedReferences {
    private static final ScopedValue<CapturedReferences> CURRENT = ScopedValue.newInstance();
    private final Set<PersonIdentity> writers = new HashSet<>();
    private boolean root = true;

    /** Only entries on the saved item belong to its discussion. Writers remain in scope on linked items. */
    public static void endRoot() {
        if (CURRENT.isBound()) CURRENT.get().root = false;
    }

    public static void writer(PersonIdentity writer) {
        if (CURRENT.isBound()) CURRENT.get().writers.add(writer);
    }

    public Set<PersonIdentity> writers() {
        return Set.copyOf(writers);
    }

    private final Set<Long> repositories = new HashSet<>();
    private final Set<Entry> entries = new HashSet<>();

    /** Runs the capture on this thread and records what it includes. */
    public <T> T during(Supplier<T> read) {
        return ScopedValue.where(CURRENT, this).call(read::get);
    }

    public static boolean recording() {
        return CURRENT.isBound();
    }

    public static void repository(long id) {
        if (CURRENT.isBound() && CURRENT.get().root) CURRENT.get().repositories.add(id);
    }

    public static void include(Kind kind, @Nullable Long id) {
        if (!CURRENT.isBound() || !CURRENT.get().root) return;
        if (id == null)
            throw new ItemCaptureException(ItemCaptureCode.CAPTURE_FAILED, "The work has an entry without an ID.");
        CURRENT.get().entries.add(new Entry(kind, id));
    }

    public Set<Entry> entries() {
        return Set.copyOf(entries);
    }

    /** The source repositories, by their mirror row IDs. */
    public Set<Long> repositories() {
        return Set.copyOf(repositories);
    }
}
