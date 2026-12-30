package de.tum.cit.aet.hephaestus.work.provider.quillroom;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.spi.Capabilities;
import de.tum.cit.aet.hephaestus.work.spi.CapabilitiesFixture;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Bean;

@TestComponent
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

    @Bean
    public static QuillroomStore quillroomStore() {
        return new QuillroomStore();
    }

    @Bean
    @ConditionalOnServerRole
    public static QuillroomDocuments quillroomDocuments(QuillroomStore store) {
        return new QuillroomDocuments(store);
    }
}
