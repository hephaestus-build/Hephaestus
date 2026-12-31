package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.ApplicationModule;

/** ADR 0099 makes every dependency visible in the owning module's declaration. */
@Tag("architecture")
class ModuleDeclarationTest {
    @Test
    void shouldDeclareEveryModuleAndItsAllowedDependencies() {
        for (var module : ModulithVerificationTest.applicationModules()) {
            var declaration = module.getBasePackage().getAnnotation(ApplicationModule.class);
            assertThat(declaration)
                    .as("Module %s must declare @ApplicationModule", module.getIdentifier())
                    .isPresent();
            assertThat(declaration.orElseThrow().allowedDependencies())
                    .as("Module %s must list its interfaces explicitly; an empty list is valid", module.getIdentifier())
                    .doesNotContain(ApplicationModule.OPEN_TOKEN)
                    .doesNotHaveDuplicates()
                    .allSatisfy(dependency -> assertThat(dependency).doesNotContain("*"));
        }
    }

    @Test
    void shouldExposeOnlyTheSharedLoggingPrimitivesThroughPlatformLogging() {
        var platform = ModulithVerificationTest.applicationModules()
                .getModuleByName("platform")
                .orElseThrow();
        var logging = platform.getNamedInterfaces().getByName("logging").orElseThrow();
        assertThat(logging)
                .extracting(JavaClass::getName)
                .containsExactly(LoggingUtils.class.getName(), StructuredLogKeys.class.getName());
    }

    /** Only the start-up bootstrap makes a provenance key, so no other module may reach the key material. */
    @Test
    void shouldKeepTheProvenanceKeysOutOfTheProvenanceInterface() {
        var mentoring = ModulithVerificationTest.applicationModules()
                .getModuleByName("mentoring")
                .orElseThrow();
        var provenance = mentoring.getNamedInterfaces().getByName("provenance").orElseThrow();
        String keys = "de.tum.cit.aet.hephaestus.mentoring.provenance.";
        assertThat(provenance)
                .extracting(JavaClass::getName)
                .doesNotContain(
                        keys + "ProvenanceKeys",
                        keys + "ProvenanceSigningKey",
                        keys + "ProvenanceSigningKeyRepository",
                        keys + "ProvenanceStartupConfiguration");
    }

    /** An open module would expose every type, and verification would pass over a cycle that contains it. */
    @Test
    void shouldKeepEveryModuleClosed() {
        assertThat(ModulithVerificationTest.applicationModules().stream()
                        .filter(module -> module.isOpen())
                        .map(module -> module.getIdentifier().toString()))
                .as("Keep a module closed, and publish an interface for what others use")
                .isEmpty();
    }
}
