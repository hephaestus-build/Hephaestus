package de.tum.cit.aet.hephaestus.agent.proxy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * The gateway's authorization trusts any principal that is a {@link ProxyIdentity}, so only the gateway's filters in this
 * package may create one. A public constructor or factory would let any package create the principal that the gateway
 * trusts.
 */
class ProxyIdentityCreationTest extends BaseUnitTest {

    @Test
    void shouldLetNoOtherPackageCreateTheTrustedPrincipal() {
        assertThat(ProxyIdentity.class.getDeclaredConstructors())
                .as("constructors")
                .allSatisfy(constructor -> assertThat(Modifier.isPublic(constructor.getModifiers()))
                        .as("%s is public", constructor)
                        .isFalse());
        assertThat(Arrays.stream(ProxyIdentity.class.getDeclaredMethods())
                        .filter(method -> Modifier.isStatic(method.getModifiers()))
                        .filter(method -> method.getReturnType() == ProxyIdentity.class))
                .as("factories")
                .isNotEmpty()
                .allSatisfy(factory -> assertThat(Modifier.isPublic(factory.getModifiers()))
                        .as("%s is public", factory)
                        .isFalse());
    }
}
