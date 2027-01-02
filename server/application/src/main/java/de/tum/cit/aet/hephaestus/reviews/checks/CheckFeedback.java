package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.OwnFeedbackRefDTO;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** The author's confirmed feedback for the Checks they can read now. */
@NamedInterface(name = "check", propagate = false)
public interface CheckFeedback {
    Map<UUID, List<OwnFeedbackRefDTO>> own(long workspaceId, long developerId, Collection<UUID> checkIds);

    Map<UUID, String> guidance(long workspaceId, long developerId, Set<UUID> ids, QuoteAccess access);
}
