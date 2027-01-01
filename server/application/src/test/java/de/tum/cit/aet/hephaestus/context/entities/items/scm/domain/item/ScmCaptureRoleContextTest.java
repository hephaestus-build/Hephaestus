package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.privacy.ExactPersonIdentityResolver;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemAccess;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmRepositoryAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkPins;
import de.tum.cit.aet.hephaestus.context.queries.ItemEventService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

class ScmCaptureRoleContextTest extends BaseUnitTest {
    @ParameterizedTest
    @CsvSource({"true,1", "false,0"})
    void shouldRegisterSourcesOnlyWhereReviewInputsArePrepared(boolean server, int expected) {
        new ApplicationContextRunner()
                .withUserConfiguration(ScmItemService.class, ScmCaptureConsent.class, ExactPersonIdentityResolver.class)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ScmItemAccess.class, () -> mock(ScmItemAccess.class))
                .withBean(ScmRepositoryAccess.class, () -> mock(ScmRepositoryAccess.class))
                .withBean(ScmWorkLookup.class, () -> mock(ScmWorkLookup.class))
                .withBean(IssueEvidenceVersion.class, () -> mock(IssueEvidenceVersion.class))
                .withBean(ScmWorkCapture.class, () -> mock(ScmWorkCapture.class))
                .withBean(ScmRetainedOccasionEvidence.class, () -> mock(ScmRetainedOccasionEvidence.class))
                .withBean(ScmItemTransactions.class, ScmItemTransactions::new)
                .withBean(ScmCaptureContributors.class, () -> mock(ScmCaptureContributors.class))
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(IdentityProviderLookup.class, () -> mock(IdentityProviderLookup.class))
                .withBean(People.class, () -> mock(People.class))
                .withBean(ItemEventService.class, () -> mock(ItemEventService.class))
                .withBean(OwnerScope.class, () -> mock(OwnerScope.class))
                .withBean(Removals.class, () -> mock(Removals.class))
                .withPropertyValues(RuntimeRole.SERVER_PROPERTY + "=" + server)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBeansOfType(WorkPins.class)).hasSize(expected);
                    assertThat(context.getBeansOfType(ScmCaptureConsent.class)).hasSize(expected == 0 ? 0 : 1);
                    assertThat(context.getBeansOfType(ExactPersonIdentityResolver.class))
                            .hasSize(expected == 0 ? 0 : 1);
                    if (expected > 0) {
                        var source = context.getBean(WorkPins.class);
                        for (var kind : ScmItemEvents.ALL)
                            assertThat(source.supports(new ItemRef(1, 2, kind, null)))
                                    .isTrue();
                    }
                });
    }
}
