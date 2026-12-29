import { expect, it } from "vitest";
import {
	nestedCalls,
	phasedCalls,
	agentCall,
	failedCall,
	runningCall,
} from "./review-call-fixtures";
import { callTree } from "./review-calls";

it("groups agents by workflow and phase even when the workflow arrives last", () => {
	const roots = callTree([...phasedCalls].reverse());
	expect(
		roots.map((root) => [...root.phases.values()].map((group) => group.map((node) => node.call))),
	).toStrictEqual([[[runningCall], [failedCall, agentCall]]]);
});
it("keeps an agent visible when its workflow is absent", () => {
	expect(callTree([agentCall]).map((node) => node.call)).toStrictEqual([agentCall]);
});

it("keeps a called workflow and its own agents under the calling phase", () => {
	const roots = callTree([...nestedCalls].reverse());
	expect(roots.map((root) => root.call.id)).toStrictEqual(["workflow"]);
	const child = roots[0]?.phases.get("Inspect")?.[0];
	expect(child?.call.id).toBe("child");
	expect(child?.phases.get("Check files")?.map((node) => node.call.id)).toStrictEqual(["delay"]);
});
