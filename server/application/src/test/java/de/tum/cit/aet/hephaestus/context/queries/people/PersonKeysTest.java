package de.tum.cit.aet.hephaestus.context.queries.people;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Person;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipViews;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PersonKeysTest {
    private static final Origin CODE = Origin.connection(4, IntegrationKind.GITHUB, "https://github.com");
    private static final Person ADA = new Person("ada", CODE.person("ada", null, "ada", null), false, 7L);

    private final MembershipViews memberships = mock();
    private final Removals removals = mock();
    private final PersonKeys keys = new PersonKeys(memberships, removals);

    @Test
    void shouldShowAHiddenMemberOnlyToThemselvesAndNobodyWhoIsBeingRemoved() {
        when(memberships.shown(1)).thenReturn(Map.of());
        when(memberships.hidden(1)).thenReturn(Set.of(7L));
        when(removals.removedAccounts(any())).thenReturn(Set.of());

        assertThat(keys.standing(1, List.of(ADA), 7).key(ADA)).isEqualTo("member.7");
        assertThat(keys.standing(1, List.of(ADA), 8).key(ADA)).isNull();
        assertThat(keys.standing(1, List.of(ADA)).key(ADA)).isNull();

        when(removals.removedAccounts(any())).thenReturn(Set.of(7L));
        assertThat(keys.standing(1, List.of(ADA), 7).key(ADA)).isNull();
    }
}
