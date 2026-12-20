package de.tum.cit.aet.hephaestus.delivery.action;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;

class ActionRequestTest extends BaseUnitTest {
    @Test
    void shouldRejectMissingAndMismatchedRestoreScopes() {
        var constructor = ActionRequest.class.getDeclaredConstructors()[0];
        assertThatThrownBy(() -> constructor.newInstance(
                        ActionKind.FILE_ISSUE,
                        null,
                        "lane",
                        "key",
                        "delivery",
                        JsonNodeFactory.instance.objectNode(),
                        null,
                        3,
                        null,
                        null,
                        null))
                .hasCauseInstanceOf(IllegalArgumentException.class);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> request(ActionKind.FILE_ISSUE, RestoreScope.NotNeeded.INSTANCE));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> request(ActionKind.DELIVER_FEEDBACK, new RestoreScope.SourceTime(Instant.EPOCH)));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> request(ActionKind.EMAIL, new RestoreScope.Target("work:1", Instant.EPOCH)));
    }

    @Test
    void shouldRejectFollowUpDataForAnUnknownCheck() {
        assertThatThrownBy(() -> new CheckResult.WithFollowUp(new CheckResult.Unknown(), new RestoreFollowUp.Data() {}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectFollowUpDataForAnUnprovableCheck() {
        assertThatThrownBy(() -> new CheckResult.WithFollowUp(
                        new CheckResult.Unprovable("history-hidden"), new RestoreFollowUp.Data() {}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static ActionRequest request(ActionKind kind, RestoreScope scope) {
        return ActionRequest.keyedByIdempotency(
                kind,
                1L,
                "lane",
                "key",
                JsonNodeFactory.instance.objectNode(),
                new ActionRequest.Options(null, 3, null, null, scope));
    }
}
