package de.tum.cit.aet.hephaestus.connections.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionResources;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Each kind that can have a connection answers what its connections hold, in every process. A process without the answer
 * must not start: "no overlap" would let a removal reach what a live connection uses.
 */
class HeldResourcesTest extends BaseUnitTest {
    private static final PublicApiUrls URLS = new PublicApiUrls(AuthPropertiesFixture.defaults());

    @ParameterizedTest
    @EnumSource(value = IntegrationKind.class, mode = EnumSource.Mode.EXCLUDE, names = "FIGMA")
    void shouldRefuseToStartWhenAKindHasNoAnswer(IntegrationKind missing) {
        List<HeldResources> others = HeldResourcesFixture.ofEachKind(URLS).stream()
                .filter(answers -> answers.kind() != missing)
                .toList();

        assertThatThrownBy(() -> resources(others))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(missing.name());
    }

    @Test
    void shouldStartWithoutAnAnswerOfAKindThatCanHaveNoConnection() {
        var held = HeldResourcesFixture.ofEachKind(URLS);

        assertThat(held).extracting(HeldResources::kind).doesNotContain(IntegrationKind.FIGMA);
        assertThatCode(() -> resources(held)).doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseToStartWhenTwoAnswersClaimAKind() {
        List<HeldResources> twice = new ArrayList<>(HeldResourcesFixture.ofEachKind(URLS));
        twice.addAll(HeldResourcesFixture.ofEachKind(URLS));

        assertThatThrownBy(() -> resources(twice)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldAnswerForEachKindWithoutTheServerRoleAndWithoutAnyIntegration() {
        var types = HeldResourcesFixture.ofEachKind(URLS).stream()
                .map(Object::getClass)
                .toArray(Class<?>[]::new);

        var off = Stream.concat(
                        Stream.of(RuntimeRole.SERVER_PROPERTY),
                        Arrays.stream(IntegrationKind.values())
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
                                IntegrationKind.OUTLINE));
    }

    private static ConnectionResources resources(List<HeldResources> held) {
        return HeldResourcesFixture.resources(
                mock(ConnectionRepository.class), mock(ConnectionWebhooks.class), mock(CredentialReader.class), held);
    }
}
