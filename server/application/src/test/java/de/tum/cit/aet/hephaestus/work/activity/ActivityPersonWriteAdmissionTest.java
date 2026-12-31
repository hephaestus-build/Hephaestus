package de.tum.cit.aet.hephaestus.work.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.spi.ActivityScmFacts;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class ActivityPersonWriteAdmissionTest extends BaseUnitTest {
    @Mock
    private ActivityScmFacts users;

    @Mock
    private Removals removals;

    @Test
    void shouldRefuseAMissingActorWithoutInventingAnIdentity() {
        when(users.user(91L)).thenReturn(Optional.empty());
        assertThat(new ActivityPersonWriteAdmission(users, removals).holdActor(91L))
                .isFalse();
        verifyNoInteractions(removals);
    }

    @Test
    void shouldRefuseASuppressedActorByItsProviderAndNativeIdentity() {
        when(users.user(91L)).thenReturn(Optional.of(actor(91L, 8L, 4242L)));
        when(users.user(92L)).thenReturn(Optional.of(actor(92L, 9L, 4242L)));
        when(removals.holdForWrite(List.of(new PersonIdentity(8L, "4242", null))))
                .thenReturn(false);
        when(removals.holdForWrite(List.of(new PersonIdentity(9L, "4242", null))))
                .thenReturn(true);
        var admission = new ActivityPersonWriteAdmission(users, removals);
        assertThat(admission.holdActor(91L)).isFalse();
        assertThat(admission.holdActor(92L)).isTrue();
    }

    private static User actor(long id, long providerId, long nativeId) {
        var provider = new IdentityProvider();
        provider.setId(providerId);
        var actor = new User();
        actor.setId(id);
        actor.setNativeId(nativeId);
        actor.setProviderId(Objects.requireNonNull(provider.getId()));
        return actor;
    }
}
