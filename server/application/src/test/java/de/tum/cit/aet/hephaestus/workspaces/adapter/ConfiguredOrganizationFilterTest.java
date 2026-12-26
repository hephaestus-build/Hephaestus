package de.tum.cit.aet.hephaestus.workspaces.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("unit")
class ConfiguredOrganizationFilterTest {

    @Test
    void shouldAllowEveryOrganizationWhenTheListNamesNone() {
        var filter = filter(Set.of(" "));

        assertThat(filter.isSet()).isFalse();
        assertThat(filter.allows("acme")).isTrue();
        assertThat(filter.allows(null)).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"acme/platform,true", "' ACME/Platform ',true", "acme,false", "acme/platform/team,false", ",false"})
    void shouldAllowOnlyTheNamedOrganizationInAnyLetterCaseWhenTheListIsSet(String login, boolean allowed) {
        var filter = filter(Set.of(" Acme/Platform "));

        assertThat(filter.isSet()).isTrue();
        assertThat(filter.allows(login)).isEqualTo(allowed);
    }

    private static ConfiguredOrganizationFilter filter(Set<String> organizations) {
        return new ConfiguredOrganizationFilter(new SyncSchedulerProperties(
                true,
                7,
                "0 0 3 * * *",
                15,
                null,
                new SyncSchedulerProperties.FilterProperties(organizations, Set.of())));
    }
}
