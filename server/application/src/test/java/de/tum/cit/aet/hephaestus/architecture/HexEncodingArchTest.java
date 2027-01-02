package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

/**
 * {@link java.util.HexFormat#of()} is the only approved hex source inside {@code context.sync.webhook}.
 * {@code Integer/Long.toHexString} drop leading zeros (e.g. {@code 0x0a → "a"}), silently
 * corrupting dedup IDs and HMAC signatures.
 */
class HexEncodingArchTest extends HephaestusArchitectureTest {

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
    void noIntegerToHexStringCall() {
        rejectToHexString(Integer.class, int.class).check(classes);
    }

    @Test
    void noLongToHexStringCall() {
        rejectToHexString(Long.class, long.class).check(classes);
    }

    private static ArchRule rejectToHexString(Class<?> boxed, Class<?> primitive) {
        return noClasses()
                .that()
                .resideInAnyPackage(WEBHOOK_PACKAGES)
                .should()
                .callMethod(boxed, "toHexString", primitive)
                .because(boxed.getSimpleName() + ".toHexString drops leading zeros — use HexFormat.of()");
    }
}
