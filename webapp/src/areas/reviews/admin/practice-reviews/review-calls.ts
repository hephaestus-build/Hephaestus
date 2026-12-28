import type { Call } from "./review-call-types";

interface CallNode {
	call: Call;
	phases: Map<string | undefined, Call[]>;
}

/** A child can precede its workflow. Keep calls with a missing parent visible. */
export function callTree(calls: readonly Call[]): CallNode[] {
	const workflows = new Map<string, CallNode>();
	for (const call of calls) {
		if (call.kind === "WORKFLOW") {
			workflows.set(call.id, { call, phases: new Map() });
		}
	}
	const roots: CallNode[] = [];
	for (const call of calls) {
		const workflow =
			call.kind === "AGENT" && call.parent !== undefined ? workflows.get(call.parent) : undefined;
		if (!workflow) {
			roots.push(workflows.get(call.id) ?? { call, phases: new Map() });
			continue;
		}
		const group = workflow.phases.get(call.phase);
		if (group) {
			group.push(call);
		} else {
			workflow.phases.set(call.phase, [call]);
		}
	}
	return roots;
}
