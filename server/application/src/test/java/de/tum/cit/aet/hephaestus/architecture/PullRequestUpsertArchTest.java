package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestWriter;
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

        assertThat(callers).containsExactly(PullRequestWriter.class.getName() + ".write");
    }
}
