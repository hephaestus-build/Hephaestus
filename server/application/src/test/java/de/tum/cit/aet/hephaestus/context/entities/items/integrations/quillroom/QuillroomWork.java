package de.tum.cit.aet.hephaestus.context.entities.items.integrations.quillroom;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Bean;

@TestComponent
public class QuillroomWork {
    public static final ItemKind DOCUMENT = new ItemKind("quillroom.document");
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
            public List<ActivityWord> activityWords() {
                return List.of(new ActivityWord(
                        "INKED",
                        QuillroomWork.DOCUMENT,
                        "inked",
                        new ItemDescriptor.Words("inked page", "inked pages")));
            }

            @Override
            public List<WorkType> workTypes() {
                return List.of(new WorkType(QuillroomPages.TYPE, QuillroomWork.DOCUMENT));
            }

            @Override
            public ReviewContribution reviewContribution() {
                return new ReviewContribution(
                        Set.of(QuillroomWork.DOCUMENT),
                        Set.of(new ItemEventName("quillroom.document.updated")),
                        Map.of());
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
