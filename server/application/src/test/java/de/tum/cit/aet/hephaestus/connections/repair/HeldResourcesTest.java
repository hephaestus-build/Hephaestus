package de.tum.cit.aet.hephaestus.connections.repair;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHooks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Each kind answers what its connections hold, in every process. A process without the answer must not start: "no
 * overlap" would let a removal reach what a live connection uses.
 */
class HeldResourcesTest extends BaseUnitTest {
    private static final PublicApiUrls URLS = new PublicApiUrls(AuthPropertiesFixture.defaults());

    @ParameterizedTest
    @EnumSource(IntegrationKind.class)
    void shouldRefuseToStartWhenAKindHasNoAnswer(IntegrationKind missing) {
        List<HeldResources> others = HeldResourcesFixture.ofEachKind(URLS).stream()
                .filter(answers -> answers.kind() != missing)
                .toList();

        assertThatThrownBy(() -> repairs(others))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(missing.name());
    }

    @Test
    void shouldRefuseToStartWhenTwoAnswersClaimAKind() {
        List<HeldResources> twice = new ArrayList<>(HeldResourcesFixture.ofEachKind(URLS));
        twice.addAll(HeldResourcesFixture.ofEachKind(URLS));

        assertThatThrownBy(() -> repairs(twice)).isInstanceOf(IllegalStateException.class);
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
                        .containsExactlyInAnyOrder(IntegrationKind.values()));
    }

    private static ProviderResourceRepairs repairs(List<HeldResources> held) {
        return new ProviderResourceRepairs(
                mock(ProviderResourceRepairRepository.class),
                mock(ConnectionProviderRepairRepository.class),
                mock(ConnectionRepository.class),
                mock(ConnectionHooks.class),
                mock(CredentialReader.class),
                new StaticListableBeanFactory().getBeanProvider(ProviderResourceAdapter.class),
                held,
                mock(WorkspaceSummaryQuery.class),
                Clock.systemUTC());
    }
}
