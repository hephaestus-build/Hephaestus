package de.tum.cit.aet.hephaestus.context.entities.items;

import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/** Search and the following opens share one verified page only while capturing a single change. */
public final class ChangePage {
    private static final ScopedValue<ChangePage> CURRENT = ScopedValue.newInstance();
    private @Nullable Object batch;

    private ChangePage() {}

    public static <T> T capture(Supplier<T> read) {
        return ScopedValue.where(CURRENT, new ChangePage()).call(read::get);
    }

    public static <T> @Nullable T last(Class<T> type) {
        if (!CURRENT.isBound()) return null;
        var batch = CURRENT.get().batch;
        return type.isInstance(batch) ? type.cast(batch) : null;
    }

    public static void remember(Object batch) {
        if (CURRENT.isBound()) CURRENT.get().batch = batch;
    }
}
