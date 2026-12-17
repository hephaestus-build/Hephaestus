package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestChange;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
import org.junit.jupiter.api.Test;

class PullRequestUpsertArchTest extends HephaestusArchitectureTest {

    @Test
    void shouldKeepTheNativeUpsertAndReloadTogetherWhenProvidersStorePullRequests() {
        var callers = classes.stream()
                .flatMap(type -> type.getAccessesFromSelf().stream())
                .filter(access -> access.getTargetOwner().isEquivalentTo(PullRequestRepository.class))
                .filter(access -> access.getTarget().getName().equals("upsertCore"))
                .map(access -> access.getOriginOwner().getName() + "."
                        + access.getOrigin().getName())
                .toList();

        assertThat(callers).containsExactly(PullRequestChange.class.getName() + ".upsert");
    }
}
