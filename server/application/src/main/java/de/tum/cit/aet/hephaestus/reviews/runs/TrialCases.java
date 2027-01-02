package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

/** Evaluation supplies the work for a trial. Only an owner's report reads the note. */
@NamedInterface(name = "review", propagate = false)
public interface TrialCases {
    @NamedInterface(name = "review", propagate = false)
    record SavedCase(
            UUID id,
            long workspace,
            long account,
            long item,
            String version,
            long practiceId,
            String kind,
            List<String> limitations) {}

    @NamedInterface(name = "review", propagate = false)
    record Material(ItemSnapshot snapshot, JsonNode pin) {}

    @NamedInterface(name = "review", propagate = false)
    record Availability(Instant expiresAt, boolean paused) {}

    Optional<Availability> availability(long workspace, long account, UUID id, long item, String version);

    SavedCase forTrial(long workspace, long account, UUID id);

    SavedCase require(long workspace, long account, UUID id);

    SavedCaseDTO report(long workspace, long account, UUID id);

    Optional<Material> material(SavedCase savedCase);

    static EntityNotFoundException unknown() {
        return new EntityNotFoundException("We could not find this case or comparison.");
    }
}
