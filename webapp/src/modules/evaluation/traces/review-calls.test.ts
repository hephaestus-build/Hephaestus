import { expect, it } from "vitest";
import { secondsAfter } from "@/stories/story-clock";
import {
	nestedCalls,
	phasedCalls,
	agentCall,
	failedCall,
	runningCall,
	workflowCall,
} from "./review-call-fixtures";
import { callTree, firstFailedCall, longestWait } from "./review-calls";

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

it("names the failed call that ended first, and the call before its workflow when both ended together", () => {
	const later = { ...failedCall, id: "later", endedAt: secondsAfter(failedCall.askedAt, 90) };
	const workflow = { ...workflowCall, state: "FAILED" as const, endedAt: failedCall.endedAt };
	expect(firstFailedCall([later, workflow, failedCall])?.call.id).toBe(failedCall.id);
	expect(firstFailedCall([later, failedCall, workflow])?.call.id).toBe(failedCall.id);
});

it("names no failure when no call failed or the failed call has no recorded end", () => {
	expect(firstFailedCall([agentCall, runningCall])).toBeUndefined();
	expect(firstFailedCall([{ ...failedCall, endedAt: null }])).toBeUndefined();
});

it("names the longest wait, and counts a call that never started up to its end", () => {
	const slow = { ...agentCall, id: "slow", startedAt: secondsAfter(agentCall.askedAt, 40) };
	const neverStarted = {
		...failedCall,
		startedAt: null,
		endedAt: secondsAfter(failedCall.askedAt, 75),
	};
	expect(longestWait([agentCall, slow])).toStrictEqual({ call: slow, seconds: 40 });
	expect(longestWait([slow, neverStarted])?.seconds).toBe(75);
});

it("names no wait when each call started in under a second or still waits", () => {
	const atOnce = { ...agentCall, startedAt: secondsAfter(agentCall.askedAt, 0.4) };
	const waiting = { ...runningCall, startedAt: null };
	expect(longestWait([atOnce, waiting])).toBeUndefined();
});
