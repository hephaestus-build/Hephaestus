package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaAccess.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaAccess.Predicates.targetOwner;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import de.tum.cit.aet.hephaestus.integration.scm.domain.commit.CommitObservation;
import de.tum.cit.aet.hephaestus.integration.scm.domain.commit.CommitRepository;
import org.junit.jupiter.api.Test;

class CommitWriteBoundaryArchTest extends HephaestusArchitectureTest {
    @Test
    void shouldOnlyUpsertCommitsThroughCommitObservation() {
        noClasses()
                .that()
                .doNotHaveFullyQualifiedName(CommitObservation.class.getName())
                .should()
                .accessTargetWhere(
                        targetOwner(assignableTo(CommitRepository.class)).and(target(name("upsertCommit"))))
                .because("the source of a commit determines which actor links and Git details it can replace")
                .check(classes);
    }
}
