package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaAccess.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaAccess.Predicates.targetOwner;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.nameMatching;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitObservation;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import org.junit.jupiter.api.Test;

class CommitWriteBoundaryArchTest extends HephaestusArchitectureTest {
    @Test
    void shouldOnlyUpsertCommitsThroughCommitObservation() {
        noClasses()
                .that()
                .doNotHaveFullyQualifiedName(CommitObservation.class.getName())
                .should()
                .accessTargetWhere(targetOwner(assignableTo(CommitRepository.class))
                        .and(target(nameMatching("upsert(Pushed)?Commit"))))
                .because("the source of a commit determines which actor links and Git details it can replace")
                .check(classes);
    }
}
