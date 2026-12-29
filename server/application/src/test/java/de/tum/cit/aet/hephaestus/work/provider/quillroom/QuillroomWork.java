package de.tum.cit.aet.hephaestus.work.provider.quillroom;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.spi.Capabilities;
import de.tum.cit.aet.hephaestus.work.spi.CapabilitiesFixture;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import java.util.Map;
import java.util.Set;
import org.springframework.context.annotation.Bean;

public class QuillroomWork {
    public static final IntegrationKind KIND =
            new IntegrationKind("QUILLROOM", IntegrationFamily.DOCUMENTATION, "Quillroom");

    @Bean
    public static IntegrationManifest quillroomManifest() {
        return new IntegrationManifest() {
            @Override
            public IntegrationKind kind() {
                return KIND;
            }

            @Override
            public Capabilities capabilities() {
                return CapabilitiesFixture.declaring(Set.of());
            }

            @Override
            public ReviewContribution reviewContribution() {
                return new ReviewContribution(
                        Set.of(DocumentEvents.DOCUMENT), Map.of(DocumentEvents.UPDATED, Set.of("document")), Map.of());
            }
        };
    }

    /** This handler stores no documents. Reviews owns the rows derived from work. */
    @Bean
    public static ConnectionDataErasure quillroomSourceRows() {
        return new ConnectionDataErasure() {
            @Override
            public boolean covers(IntegrationKind kind) {
                return KIND.equals(kind);
            }

            @Override
            public Rows rows() {
                return Rows.SOURCE;
            }

            @Override
            public Set<Erased> erases(IntegrationKind kind) {
                return Set.of();
            }

            @Override
            public Set<Kept> keeps(IntegrationKind kind) {
                return Set.of();
            }

            @Override
            public ErasureProgress erase(WorkspaceConnectionRef ref) {
                return ErasureProgress.DONE;
            }
        };
    }

    @Bean
    public static EventHandler quillroomDocuments() {
        return new EventHandler() {
            @Override
            public String tool() {
                return KIND.path();
            }

            @Override
            public String eventName() {
                return "document";
            }

            @Override
            public Answer handle(Event event, EventSteps steps) {
                return new Answer.Done();
            }
        };
    }
}
