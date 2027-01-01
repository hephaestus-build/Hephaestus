package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Cross-vendor message handler registry, indexed by {@link EventTypeKey}. The unified
 * resolution surface for the integration inbox consumer fleet.
 *
 * <p>Constructor-injects every {@link EventHandler} bean and builds an
 * immutable map. Duplicate keys are a fatal {@link IllegalStateException} naming both
 * offending bean classes — routing must be unambiguous, so we fail at boot rather than
 * shadow one handler with another.
 */
@Component
public class ProviderEventHandlerRegistry {

    private static final Logger log = LoggerFactory.getLogger(ProviderEventHandlerRegistry.class);

    private final Map<EventTypeKey, EventHandler> handlers;

    public ProviderEventHandlerRegistry(List<EventHandler> all) {
        Map<EventTypeKey, EventHandler> map = new HashMap<>(all.size() * 2);
        for (EventHandler handler : all) {
            var key = keyOf(handler);
            EventHandler previous = map.putIfAbsent(key, handler);
            if (previous != null) {
                throw new IllegalStateException("Duplicate EventHandler for key " + key
                        + ": "
                        + previous.getClass().getName()
                        + " conflicts with "
                        + handler.getClass().getName());
            }
        }
        this.handlers = Collections.unmodifiableMap(map);
        log.info("Registered {} EventHandler bean(s) in unified registry", handlers.size());
    }

    static EventTypeKey keyOf(EventHandler handler) {
        return new EventTypeKey(IntegrationKind.fromName(handler.tool().toUpperCase(Locale.ROOT)), handler.eventName());
    }

    /** Snapshot of the routes this server can handle now. */
    public List<EventTypeKey> enabledKeys() {
        return handlers.entrySet().stream()
                .filter(entry -> entry.getValue().isEnabled())
                .map(Map.Entry::getKey)
                .toList();
    }

    /**
     * Resolve the handler bound to the given key.
     */
    public Optional<EventHandler> resolve(@Nullable EventTypeKey key) {
        if (key == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(handlers.get(key));
    }

    /**
     * @return the number of registered handlers; useful for metrics and startup
     *     diagnostics. Stable for the lifetime of the bean.
     */
    public int handlerCount() {
        return handlers.size();
    }
}
