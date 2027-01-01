package de.tum.cit.aet.hephaestus.work.integrations.figma;

import de.tum.cit.aet.hephaestus.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaNotice;
import java.util.List;

record FigmaEvent(FigmaNotice delivery, List<Observation> observations) {
    FigmaEvent {
        observations = List.copyOf(observations);
    }
}
