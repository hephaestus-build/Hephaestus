package de.tum.cit.aet.hephaestus.context.connections.integrations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionResourcesFixture;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Each kind that can have a connection answers what its connections hold, in every process. A process without the answer
 * must not start: "no overlap" would let a removal reach what a live connection uses.
 */
class HeldResourcesTest extends BaseUnitTest {
    private static final PublicApiUrls URLS = new PublicApiUrls(AuthPropertiesFixture.defaults());

    @ParameterizedTest
    @MethodSource("de.tum.cit.aet.hephaestus.context.connections.TestTool#connectable")
    void shouldRefuseToStartWhenAKindHasNoAnswer(IntegrationKind missing) {
        List<HeldResources> others = HeldResourcesFixture.ofEachKind(URLS).stream()
                .filter(answers -> !answers.kind().equals(missing))
                .toList();

        assertThatThrownBy(() -> ConnectionResourcesFixture.resources(others))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(missing.name());
    }

    @Test
    void shouldStartWithAnAnswerForEachConnectableKind() {
        var held = HeldResourcesFixture.ofEachKind(URLS);

        assertThat(held).extracting(HeldResources::kind).contains(IntegrationKind.FIGMA);
        assertThatCode(() -> ConnectionResourcesFixture.resources(held)).doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseToStartWhenTwoAnswersClaimAKind() {
        List<HeldResources> twice = new ArrayList<>(HeldResourcesFixture.ofEachKind(URLS));
        twice.addAll(HeldResourcesFixture.ofEachKind(URLS));

        assertThatThrownBy(() -> ConnectionResourcesFixture.resources(twice)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldAnswerForEachKindWithoutTheServerRoleAndWithoutAnyIntegration() {
        var types = HeldResourcesFixture.ofEachKind(URLS).stream()
                .map(Object::getClass)
                .toArray(Class<?>[]::new);

        var off = Stream.concat(
                        Stream.of(RuntimeRole.SERVER_PROPERTY),
                        IntegrationKind.linked()
                                .map(kind ->
                                        "hephaestus.integration." + kind.name().toLowerCase(Locale.ROOT) + ".enabled"))
                .map(property -> property + "=false")
                .toArray(String[]::new);

        new ApplicationContextRunner()
                .withBean(PublicApiUrls.class, () -> URLS)
                .withUserConfiguration(types)
                .withPropertyValues(off)
                .run(context -> assertThat(
                                context.getBeansOfType(HeldResources.class).values())
                        .extracting(HeldResources::kind)
                        .containsExactlyInAnyOrder(
                                IntegrationKind.GITHUB,
                                IntegrationKind.GITLAB,
                                IntegrationKind.SLACK,
                                IntegrationKind.OUTLINE,
                                IntegrationKind.FIGMA));
    }
}
