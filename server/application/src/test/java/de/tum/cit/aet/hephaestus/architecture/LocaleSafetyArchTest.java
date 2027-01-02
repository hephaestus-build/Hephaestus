package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.lang.ArchRule;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * Default-locale case folding corrupts ASCII on Turkish-locale JVMs (dotted-i bug). Error Prone's
 * {@code StringCaseLocaleUsage} rejects a case fold without a locale everywhere; inside the webhook
 * package the subject grammar must not depend on the JVM locale at all, so its second suggestion,
 * {@link Locale#getDefault()}, is banned there too.
 */
class LocaleSafetyArchTest extends HephaestusArchitectureTest {

    /**
     * The endpoint for every provider, the folders {@code webhooks} and {@code connections} of each provider, and what
     * stores the delivery. The code that proves and names a delivery of Outline and Slack is in their connections.
     */
    private static final String[] WEBHOOK_PACKAGES = {
        "..context..sync.[webhook|webhooks|inbox]..",
        "..context.connections.inbox..",
        "..context.integrations.*.connections.."
    };

    @Test
    void noLocaleGetDefault() {
        ArchRule rule = noClasses()
                .that()
                .resideInAnyPackage(WEBHOOK_PACKAGES)
                .should()
                .callMethod(Locale.class, "getDefault")
                .because("Locale.getDefault() threads JVM-default locale into case-folds — use Locale.ROOT");
        rule.check(classes);
    }
}
