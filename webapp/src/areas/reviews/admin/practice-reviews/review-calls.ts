import { definitionFor } from "@/components/patterns/status/status-def";
import type { Call, CallNames } from "./review-call-types";

export function personName(id: string, names?: CallNames) {
	return definitionFor(names?.people ?? {}, id, "Somebody in this review");
}
export function practiceName(key: string, names?: CallNames) {
	return definitionFor(names?.practices ?? {}, key, key);
}

export interface CallNode {
	call: Call;
	phases: Map<string | undefined, CallNode[]>;
}

/** A child can precede its workflow. Keep calls with a missing parent visible. */
export function callTree(calls: readonly Call[]): CallNode[] {
	const nodes = new Map(
		calls.map((call): [string, CallNode] => [call.id, { call, phases: new Map() }]),
	);
	const roots: CallNode[] = [];
	for (const node of nodes.values()) {
		const { parent, phase } = node.call;
		const workflow = parent === undefined ? undefined : nodes.get(parent);
		if (workflow?.call.kind !== "WORKFLOW" || workflow === node) {
			roots.push(node);
			continue;
		}
		const group = workflow.phases.get(phase);
		if (group) {
			group.push(node);
		} else {
			workflow.phases.set(phase, [node]);
		}
	}
	return roots;
}
