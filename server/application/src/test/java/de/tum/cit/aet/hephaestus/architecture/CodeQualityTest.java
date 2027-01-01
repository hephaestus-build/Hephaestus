package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.ai.contract.PersonalReviews;
import de.tum.cit.aet.hephaestus.ai.contract.ReportDrafts;
import de.tum.cit.aet.hephaestus.connections.connection.audit.ConnectionAuditAccountErasureAdapter;
import de.tum.cit.aet.hephaestus.operations.research.ResearchDisclosureAccountErasureAdapter;
import de.tum.cit.aet.hephaestus.platform.events.EventPublicationStore;
import de.tum.cit.aet.hephaestus.work.spi.SourcePeople;
import de.tum.cit.aet.hephaestus.work.spi.ToolPersonRows;
import de.tum.cit.aet.hephaestus.work.spi.ToolWorkPeople;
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
                        || javaClass.isAssignableTo(
                                JavaClass.Predicates.resideInAPackage(BASE_PACKAGE + ".accounts.privacy.spi.."))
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

        /*
         * Spring's JDBC templates and clients run SQL that neither the tenancy statement inspector nor the
         * repository query rules can see. Configuration hands them to libraries. platform.persistence
         * and the two named classes hold the schema infrastructure that has to run outside a
         * repository's transaction, and the person-data boundary has its own guard.
         */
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
                    .and(DescribedPredicate.not(CONFIGURATION))
                    .and(DescribedPredicate.not(PERSON_DATA_BOUNDARY))
                    .should()
                    .dependOnClassesThat()
                    .resideInAPackage("org.springframework.jdbc.core..")
                    .because("SQL belongs in a Spring Data repository method (JPQL or native @Query), where the "
                            + "tenancy inspector and the repository rules apply to it")
                    .check(classes);
        }
    }
}
