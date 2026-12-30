package de.tum.cit.aet.hephaestus.agentruns.gateway;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.TestSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.spi.EndedRunInputs;
import java.util.Set;

/** Drives review admission and the gateway fixture synchronously. */
public record SandboxDispatcher(
        TestSandboxes sandboxes, AgentRuns runs, int limit, EndedRunInputs inputs, RunAdmission admission) {
    private static final int PAGE = 64;

    public void dispatch() {
        inputs.releaseEnded();
        int room = limit - sandboxes.live(AgentSandboxKind.REVIEW);
        if (room <= 0) return;
        var kinds = Set.of(AgentRunKind.REVIEW);
        var pass = admission.pass(kinds);
        try {
            for (int offset = 0; room > 0; offset += PAGE) {
                var page = runs.due(kinds, offset, PAGE);
                pass.read(page);
                for (var due : page) {
                    if (sandboxes.hasLive(due.run().workspaceId(), due.concurrencyKey()) || !pass.admits(due)) continue;
                    sandboxes.ensure(due.run().workspaceId(), due.concurrencyKey(), AgentSandboxKind.REVIEW);
                    if (--room == 0) return;
                }
                if (page.size() < PAGE) return;
            }
        } finally {
            pass.ended();
        }
    }
}
