package de.tum.cit.aet.hephaestus.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaMethod;
import de.tum.cit.aet.hephaestus.architecture.HephaestusArchitectureTest;
import jakarta.persistence.Entity;
import org.junit.jupiter.api.Test;

class FilingQueueArchTest extends HephaestusArchitectureTest {
    @Test
    void shouldKeepReportContentOutOfInstanceWideFilingScans() {
        var entityReads = classes.get(ProductFeedbackFilingRepository.class).getMethods().stream()
                .filter(method -> method.getReturnType().getAllInvolvedRawTypes().stream()
                        .anyMatch(type -> type.isAnnotatedWith(Entity.class)))
                .map(JavaMethod::getName)
                .toList();

        assertThat(entityReads)
                .as("Only locked writes and the reporter's own list need whole filings, including drafts and answers")
                .isSubsetOf("lock", "lockAllByAccount", "lockAllByWorkspace", "findAllByAccount");
    }
}
