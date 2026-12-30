package de.tum.cit.aet.hephaestus.architecture;

import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.security.web.SecurityFilterChain;

class SecurityFilterChainArchitectureTest extends HephaestusArchitectureTest {

    @Test
    void onlyTheListedConfigurationsDeclareFilterChains() {
        ArchRule rule = ArchRuleDefinition.methods()
                .that()
                .haveRawReturnType(SecurityFilterChain.class)
                .should()
                .beDeclaredInClassesThat()
                .haveFullyQualifiedName("de.tum.cit.aet.hephaestus.SecurityConfig")
                .orShould()
                .beDeclaredInClassesThat()
                .haveFullyQualifiedName("de.tum.cit.aet.hephaestus.aimodels.proxy.LlmProxySecurityConfig")
                // accounts.auth (ADR 0017) owns the oauth2Login filter chain — the user-facing login
                // flow is its own architectural concern, deliberately separate from the
                // resource-server chain in SecurityConfig.
                .orShould()
                .beDeclaredInClassesThat()
                .haveFullyQualifiedName("de.tum.cit.aet.hephaestus.accounts.auth.config.AuthSecurityConfig")
                // The host API takes only an editor's host session (ADR 0175), whose rules Workspaces owns.
                .orShould()
                .beDeclaredInClassesThat()
                .haveFullyQualifiedName("de.tum.cit.aet.hephaestus.workspaces.host.HostApiSecurityConfiguration")
                // The runtime calls back on a port of its own, with the token of the installation.
                .orShould()
                .beDeclaredInClassesThat()
                .haveFullyQualifiedName("de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeConnectorConfiguration");
        rule.check(classes);
    }
}
