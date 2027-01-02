package de.tum.cit.aet.hephaestus.mentoring.privacy.export;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Section;
import java.util.List;
import tools.jackson.databind.ObjectMapper;

/** A projection inside Hephaestus. Only its adapter reads the underlying messages, feedback or grants. */
public interface ConversationContent {
    List<Section> sections(long accountId, ObjectMapper mapper);
}
