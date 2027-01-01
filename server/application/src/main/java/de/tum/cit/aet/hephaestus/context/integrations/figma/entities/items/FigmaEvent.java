package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaNotice;
import java.util.List;

record FigmaEvent(FigmaNotice delivery, List<Observation> observations) {
    FigmaEvent {
        observations = List.copyOf(observations);
    }
}
