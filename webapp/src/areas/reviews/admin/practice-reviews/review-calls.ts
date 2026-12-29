import type { ReviewCall, ReviewContentState } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { durationText } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";

export interface CallNames {
	people: Readonly<Record<string, string>>;
	practices: Readonly<Record<string, string>>;
}

export function personName(id: string, names?: CallNames) {
	return definitionFor(names?.people ?? {}, id, "Somebody in this review");
}
export function practiceName(key: string, names?: CallNames) {
	return definitionFor(names?.practices ?? {}, key, key);
}

export interface CallNode {
	call: ReviewCall;
	phases: Map<string | null, CallNode[]>;
}

/** A child can precede its workflow. Keep calls with a missing parent visible. */
export function callTree(calls: readonly ReviewCall[]): CallNode[] {
	const nodes = new Map(
		calls.map((call): [string, CallNode] => [call.id, { call, phases: new Map() }]),
	);
	const roots: CallNode[] = [];
	for (const node of nodes.values()) {
		const { parentId, phase } = node.call;
		const workflow = parentId === null ? undefined : nodes.get(parentId);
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
export function callsContentMessage(state: ReviewContentState): string | undefined {
	switch (state) {
		case "SHOWN": {
			return undefined;
		}
		case "HIDDEN": {
			return "The calls of this review are hidden.";
		}
		case "UNAVAILABLE": {
			return "The evidence for these calls is no longer available.";
		}
		default: {
			return "Unknown access state for these calls.";
		}
	}
}

export function reviewDuration(ms: number) {
	const seconds = Math.round(ms / 1000);
	if (seconds >= 60 && seconds < 3600 && seconds % 60 !== 0) {
		return `${Math.floor(seconds / 60)} min ${seconds % 60} s`;
	}
	return ms > 0 && ms < 1000 ? `${formatNumber(Math.round(ms))} ms` : durationText(ms / 1000);
}
