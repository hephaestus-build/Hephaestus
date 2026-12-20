package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventState;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record ItemEventView(
        ItemEventName name, @Nullable String itemVersion, ItemEventState state, Instant occurredAt) {}
