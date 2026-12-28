import { expect, it } from "vitest";
import { reviewCalls, agentCall, failedCall, runningCall } from "./review-call-fixtures";
import { callTree } from "./review-calls";

it("groups agents by workflow and phase even when the workflow arrives last", () => {
	const roots = callTree([...reviewCalls].reverse());
	expect(roots.map((root) => [...root.phases.values()])).toStrictEqual([
		[[runningCall], [failedCall, agentCall]],
	]);
});
it("keeps an agent visible when its workflow is absent", () => {
	expect(callTree([agentCall]).map((node) => node.call)).toStrictEqual([agentCall]);
});
