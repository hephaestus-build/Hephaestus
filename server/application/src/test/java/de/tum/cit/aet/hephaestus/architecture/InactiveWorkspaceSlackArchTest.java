package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackCalls.Purpose;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Hephaestus sends and reads nothing in Slack for a workspace that is not active. The three exceptions are each a
 * {@link Purpose}, and this lists every place that names one.
 */
class InactiveWorkspaceSlackArchTest extends HephaestusArchitectureTest {
    @Test
    void shouldReachSlackForAnInactiveWorkspaceOnlyFromTheListedCallers() {
        assertThat(classes.stream()
                        .filter(type -> !type.isEquivalentTo(Purpose.class))
                        .flatMap(InactiveWorkspaceSlackArchTest::purposes))
                .containsExactlyInAnyOrder(
                        "PERSON_ERASURE: SlackReplyDeletionAdapter.delete",
                        "PERSON_ERASURE: MentorSlackRetraction.retract",
                        "CONSENT_WITHDRAWAL: SlackInteractivityHandler.confirmSlackOptOut",
                        "RESTORE_READBACK: SlackMessageService.readRestoreMessages",
                        "RESTORE_READBACK: SlackDeliveryMarkers.scan",
                        "RESTORE_READBACK: MentorSlackEffectAdapter.check",
                        "RESTORE_READBACK: SlackJoinAdapter.check");
        assertThat(classes.get(SlackMessageService.class).getAccessesToSelf().stream()
                        .filter(access -> access.getTarget().getName().equals("readRestoreMessages"))
                        .filter(access -> inProduction(access.getOriginOwner()))
                        .map(InactiveWorkspaceSlackArchTest::caller))
                .containsOnly("SlackPostAdapter.checkHistory");
    }

    private static Stream<String> purposes(JavaClass type) {
        return type.getFieldAccessesFromSelf().stream()
                .filter(access -> access.getTargetOwner().isEquivalentTo(Purpose.class))
                .filter(access -> !access.getTarget().getName().equals(Purpose.WORK.name()))
                .map(access -> access.getTarget().getName() + ": " + caller(access))
                .distinct();
    }

    private static String caller(JavaAccess<?> access) {
        return access.getOriginOwner().getSimpleName() + "."
                + access.getOrigin().getName();
    }
}
