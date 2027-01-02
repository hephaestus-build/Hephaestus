package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

// Review capture must exclude developer reactions, which could bias checks toward accepted feedback.
class ReviewContextReactionFirewallTest extends HephaestusArchitectureTest {

    private static final String CONTEXT_PROVIDERS = "..reviews.[runs|evidence|requests].[context|job]..";
    private static final String REACTION_PACKAGE = "..mentoring.conversations.feedback.response..";

    @Test
    void shouldKeepReactionsOutOfReviewContextProviders() {
        ArchRule rule = noClasses()
                .that()
                .resideInAnyPackage(CONTEXT_PROVIDERS, "..evaluation.cases..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage(REACTION_PACKAGE)
                .because("a review reads the work blind to how developers answered earlier checks "
                        + "(ADR 0021 F-9); reaction-aware behaviour belongs in the delivery layer");
        rule.check(classes);
    }
}
