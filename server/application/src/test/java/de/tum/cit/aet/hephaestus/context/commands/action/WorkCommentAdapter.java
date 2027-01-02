package de.tum.cit.aet.hephaestus.context.commands.action;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import tools.jackson.databind.JsonNode;

/**
 * Carries {@link ActionTestSupport#WORK_COMMENT}, which no adapter of the server does, so the outbox of the tests can
 * claim, check and order its actions. It sends nothing.
 */
@TestComponent
public class WorkCommentAdapter implements ActionAdapter {
    @Override
    public ActionKind kind() {
        return ActionTestSupport.WORK_COMMENT;
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        return new ActionResult.Abandoned();
    }

    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return InactiveWorkspace.ADAPTER_DECIDES;
    }

    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return true;
    }

    @Override
    public @Nullable ActionStopReason switchedOff(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return null;
    }

    @Override
    public CheckResult check(ActionCheck check) {
        return new CheckResult.Unknown();
    }

    @Override
    public void holdOwner(ActionRef action) {}

    @Override
    public void ended(ActionEnded ended) {}
}
