package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** IntegrationEvents confirms the revision before routing. Capture while the provider still has that head. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Slf4j
class ChangedFiles {
    private final WorkItems items;
    private final WorkReads reads;

    @EventListener
    public void capture(Observation.Observed observation) {
        var cause = observation.cause();
        var event = observation.event();
        String item = event.item();
        if (cause.run().isPresent()
                || observation.delivery().isEmpty()
                || item == null
                || event.version().isEmpty()
                || !Set.of(Observation.Kind.OPENED, Observation.Kind.READY, Observation.Kind.VERSION)
                        .contains(event.kind())) return;
        long workspace = cause.receiver().workspaceId();
        long connection = cause.receiver().connectionId();
        long id = Long.parseLong(item);
        var kind = items.kinds(workspace, Set.of(id)).get(id);
        if (kind == null) return;
        try {
            var reader = reads.bind(workspace, connection, 0, Purpose.WORK);
            var declaration = reader.kinds().get(kind);
            if (declaration == null || !declaration.common().equals("change")) return;
            var address = new Address(
                    kind, item, "change", Optional.empty(), event.version().map(ProviderVersion::value));
            var owner = UUID.nameUUIDFromBytes((workspace + "/" + connection + "/" + item + "/"
                            + event.version().orElseThrow().value())
                    .getBytes(StandardCharsets.UTF_8));
            var captured = reads.captureChanges(workspace, connection, owner, address);
            captured.gap()
                    .ifPresent(reason -> log.warn(
                            "Incomplete change capture: workspace={}, connection={}, item={}, files={}, reason={}",
                            workspace,
                            connection,
                            id,
                            captured.opened(),
                            reason));
        } catch (SecurityException refused) {
            log.warn("Change capture refused: workspace={}, connection={}, item={}", workspace, connection, id);
        }
    }
}
