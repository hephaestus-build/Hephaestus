package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaAccess.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaAccess.Predicates.targetOwner;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueWriter;
import org.junit.jupiter.api.Test;

class IssueWriteBoundaryArchTest extends HephaestusArchitectureTest {
    @Test
    void shouldAllowOnlyTheIssueWriterToUpsertIssueCoreFields() {
        noClasses()
                .that()
                .doNotHaveFullyQualifiedName(IssueWriter.class.getName())
                .should()
                .accessTargetWhere(
                        targetOwner(assignableTo(IssueRepository.class)).and(target(name("upsertCore"))))
                .because("the issue writer decides when a reused number must match the stored native ID")
                .check(classes);
    }
}
