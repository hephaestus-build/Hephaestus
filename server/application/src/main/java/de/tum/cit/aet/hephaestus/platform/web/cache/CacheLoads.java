package de.tum.cit.aet.hephaestus.platform.web.cache;

import com.github.benmanes.caffeine.cache.AsyncCache;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Loads a Caffeine entry whose load blocks, such as a database read, a Git read or an HTTP call. Caffeine runs a
 * synchronous loader inside {@code ConcurrentHashMap.compute}, under the map bin's lock, so a blocking load would stall
 * every write to that bin and every caller of the same key. Here the lock only installs a future: the caller that
 * installed it loads the value on its own thread, outside the lock, and the callers of the same key wait on the future,
 * which unmounts a virtual thread. An entry invalidated while it loads is not put back. A load that fails throws to the
 * caller that ran it, and each caller that waited on it loads the key itself, as with a synchronous cache.
 */
public final class CacheLoads {

    private CacheLoads() {}

    /** The cached value of {@code key}, or one that {@code load} returns now on this thread. */
    public static <K, V> V get(AsyncCache<K, V> cache, K key, Function<K, V> load) {
        return get(cache, key, load, null);
    }

    /**
     * As {@link #get(AsyncCache, Object, Function)}, for a caller that has no time after {@code end}. It waits for the
     * load of another caller only until then. Its own {@code load} must end in time itself.
     *
     * @throws IllegalStateException with a {@link TimeoutException} as its cause, if the load of another caller takes longer
     */
    public static <K, V> V get(AsyncCache<K, V> cache, K key, Function<K, V> load, @Nullable Instant end) {
        var loading = new CompletableFuture<V>();
        var installed = new AtomicBoolean();
        CompletableFuture<V> value = cache.get(key, (unusedKey, unusedExecutor) -> {
            installed.set(true);
            return loading;
        });
        if (installed.get()) {
            try {
                V loaded = load.apply(key);
                loading.complete(loaded);
                return loaded;
            } catch (RuntimeException failure) {
                loading.completeExceptionally(failure);
                throw failure;
            }
        }
        try {
            if (end == null) return value.join();
            return value.get(Math.max(0, Duration.between(Instant.now(), end).toMillis()), TimeUnit.MILLISECONDS);
        } catch (CompletionException | ExecutionException failed) {
            cache.asMap().remove(key, value);
            return get(cache, key, load, end);
        } catch (TimeoutException late) {
            throw new IllegalStateException("The load of another caller takes too long", late);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while another caller loads", interrupted);
        }
    }
}
