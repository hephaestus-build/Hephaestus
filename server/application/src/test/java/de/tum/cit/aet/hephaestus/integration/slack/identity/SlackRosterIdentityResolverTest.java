package de.tum.cit.aet.hephaestus.integration.slack.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.integration.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipRoster;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SlackRosterIdentityResolverTest extends BaseUnitTest {
    private static final PersonIdentity ADA = new PersonIdentity(3L, "U1", "T1");

    private final GitProviderRegistry providers = mock(GitProviderRegistry.class);
    private final MembershipRoster memberships = mock(MembershipRoster.class);
    private final SlackMessageService slack = mock(SlackMessageService.class);
    private final PersonProcessingSuppression suppression = mock(PersonProcessingSuppression.class);
    private final SlackRosterIdentityResolver resolver =
            new SlackRosterIdentityResolver(providers, memberships, slack, suppression);

    @Test
    void humanRosterUsesTheExactNativeTeamAndKnownNameBeforeAttributingTheAccount() {
        when(providers.resolveProviderId("SLACK", "https://slack.com")).thenReturn(3L);
        when(slack.humanDisplayName(7L, "T1", "U1")).thenReturn(Optional.of("Ada"));
        when(memberships.admitMembers(7L, Map.of(ADA, "Ada"))).thenReturn(Map.of(ADA, 55L));
        assertThat(resolver.displayName(7L, "T1", "U1")).contains("Ada");
        assertThat(resolver.humanAccountId(7L, "T1", "U1", "Ada")).contains(55L);
    }

    @Test
    void aBotOrUnavailableHumanProfileHasNoName() {
        when(providers.resolveProviderId("SLACK", "https://slack.com")).thenReturn(3L);
        when(slack.humanDisplayName(7L, "T1", "B1")).thenReturn(Optional.empty());
        assertThat(resolver.displayName(7L, "T1", "B1")).isEmpty();
        verify(memberships, never()).admitMembers(anyLong(), any());
    }

    @Test
    void aDepartedMembershipCannotRejoinThroughMessageIngestion() {
        when(providers.resolveProviderId("SLACK", "https://slack.com")).thenReturn(3L);
        when(memberships.admitMembers(7L, Map.of(ADA, "Ada"))).thenReturn(Map.of());
        assertThat(resolver.humanAccountId(7L, "T1", "U1", "Ada")).isEmpty();
    }

    @Test
    void anErasedNativeIdentityIsNeitherLookedUpNorRecreated() {
        when(providers.resolveProviderId("SLACK", "https://slack.com")).thenReturn(3L);
        when(suppression.isSuppressed(3L, "U1", "T1")).thenReturn(true);
        assertThat(resolver.displayName(7L, "T1", "U1")).isEmpty();
        assertThat(resolver.humanAccountId(7L, "T1", "U1", "Ada")).isEmpty();
        verify(slack, never()).humanDisplayName(7L, "T1", "U1");
        verify(memberships, never()).admitMembers(anyLong(), any());
    }
}
