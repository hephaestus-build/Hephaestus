package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.HephaestusArchitectureTest.classes;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemChecksSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmissionPins;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPins;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

@Tag("architecture")
class WorkReadArchitectureTest {
    @Test
    void everyIntegrationReadsStoredWorkThroughItsOwnReader() {
        assertThat(classes.stream().filter(type -> !type.isInterface() && type.isAssignableTo(Integration.Read.class)))
                .isNotEmpty()
                .allSatisfy(reader -> assertThat(reader.isAssignableTo(WorkRead.class))
                        .as(reader.getName())
                        .isTrue());
    }

    @Test
    void noOtherCollectionRegistersWorkReadersOrTheirPolicies() {
        assertThat(classes.stream()
                        .flatMap(type -> type.getFields().stream())
                        .filter(field -> field.getRawType().isAssignableTo(Iterable.class)
                                || field.getRawType().isAssignableTo(Map.class)
                                || field.getRawType().isAssignableTo(ObjectProvider.class))
                        .filter(field ->
                                field.getAllInvolvedRawTypes().stream().anyMatch(WorkReadArchitectureTest::reader))
                        .map(field -> field.getFullName()))
                .isEmpty();
    }

    private static boolean reader(JavaClass type) {
        return !type.isAssignableTo(SubmissionPins.class)
                && Stream.of(Integration.Read.class, WorkPins.class, ItemSourceAccess.class, ItemChecksSource.class)
                        .anyMatch(type::isAssignableTo);
    }
}
