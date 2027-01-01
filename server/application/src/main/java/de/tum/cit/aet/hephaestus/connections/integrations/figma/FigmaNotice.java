package de.tum.cit.aet.hephaestus.connections.integrations.figma;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public record FigmaNotice(UUID selection, String scope, String event, String file, Optional<String> comment, Instant at)
        implements Event.Connection {}
