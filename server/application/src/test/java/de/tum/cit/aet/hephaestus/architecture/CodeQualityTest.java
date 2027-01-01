package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.ai.usage.contract.PersonalReviews;
import de.tum.cit.aet.hephaestus.ai.usage.contract.ReportDrafts;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourcePeople;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolPersonRows;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolWorkPeople;
import de.tum.cit.aet.hephaestus.context.privacy.connections.ConnectionAuditAccountErasureAdapter;
import de.tum.cit.aet.hephaestus.evaluation.studies.ResearchDisclosureAccountErasureAdapter;
import de.tum.cit.aet.hephaestus.platform.persistence.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.repository.Repository;

/** Keeps SQL where the tenancy inspector and the repository rules read it. */
class CodeQualityTest extends HephaestusArchitectureTest {

    @Nested
    class DataAccessTests {

        /* A @Configuration class, or a class nested in one such as the post-processor it registers. */
        private static final DescribedPredicate<JavaClass> CONFIGURATION = DescribedPredicate.describe(
                "@Configuration classes and the classes nested in them",
                javaClass -> javaClass.isMetaAnnotatedWith(Configuration.class)
                        || javaClass
                                .getEnclosingClass()
                                .map(enclosing -> enclosing.isMetaAnnotatedWith(Configuration.class))
                                .orElse(false));

        /*
         * The person-data boundary includes Accounts privacy, its SPI adapters, source owners, account
         * absorption, the two account adapters that unlink audit and disclosure records and callers of the copy fence's leased
         * session. PersonalDataMapArchTest checks erasure coverage, including tables without an entity.
         */
        private static final DescribedPredicate<JavaClass> PERSON_DATA_BOUNDARY = DescribedPredicate.describe(
                "the person-data boundary",
                javaClass -> javaClass.getPackageName().startsWith(BASE_PACKAGE + ".accounts.privacy")
                        || javaClass.getPackageName().startsWith(BASE_PACKAGE + ".platform.privacy")
                        || javaClass.isAssignableTo(
                                JavaClass.Predicates.resideInAPackage(BASE_PACKAGE + ".platform.privacy.spi.."))
                        || javaClass.isAssignableTo(SourcePeople.class)
                        || javaClass.isAssignableTo(ToolWorkPeople.class)
                        || javaClass.isAssignableTo(ToolPersonRows.class)
                        || javaClass.isAssignableTo(PersonalReviews.class)
                        || javaClass.isAssignableTo(ReportDrafts.class)
                        || javaClass.isEquivalentTo(ConnectionAuditAccountErasureAdapter.class)
                        || javaClass.isEquivalentTo(ResearchDisclosureAccountErasureAdapter.class)
                        || javaClass.isAssignableTo(AccountAbsorptionContributor.class)
                        || javaClass.getDirectDependenciesFromSelf().stream()
                                .anyMatch(dependency ->
                                        dependency.getTargetClass().isEquivalentTo(PersonDataCopyFence.Lease.class)));

        // Configuration supplies library clients. Schema infrastructure and the person-data boundary
        // have their own rules. The application connection checks JDBC and JPA statements alike.
        @Test
        void rawSqlLivesInRepositories() {
            noClasses()
                    .that()
                    .resideInAPackage(BASE_PACKAGE + "..")
                    .and()
                    .resideOutsideOfPackage(BASE_PACKAGE + ".platform.persistence..")
                    .and()
                    .doNotBelongToAnyOf(EventPublicationStore.class)
                    .and()
                    .areNotAssignableTo(Repository.class)
                    .and(DescribedPredicate.not(DeclaredSqlArchTest.JDBC_REPOSITORY))
                    .and(DescribedPredicate.not(CONFIGURATION))
                    .and(DescribedPredicate.not(PERSON_DATA_BOUNDARY))
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("org.springframework.jdbc.core..")
                    .because("SQL belongs in a Spring Data query or a JDBC repository")
                    .check(classes);
        }
    }
}
