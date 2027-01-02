import type { ReviewCall, ReviewContentState } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { asDate } from "@/lib/dates";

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

/**
 * The failed call with the earliest recorded end. When a call and the workflow that holds it
 * ended at the same time, the call is first: it is the cause.
 */
export function firstFailedCall(calls: readonly ReviewCall[]) {
	let first: { call: ReviewCall; at: Date } | undefined;
	for (const call of calls) {
		const at = asDate(call.endedAt);
		if (call.state !== "FAILED" || at === undefined) {
			continue;
		}
		const together = first !== undefined && at.getTime() === first.at.getTime();
		if (
			first === undefined ||
			at < first.at ||
			(together && first.call.kind === "WORKFLOW" && call.kind !== "WORKFLOW")
		) {
			first = { call, at };
		}
	}
	return first;
}

/**
 * The call that waited longest, from the time it was asked to its start, or to its end when it never started.
 * A call that still waits has no recorded end of its wait, and less than a second is no wait.
 */
export function longestWait(calls: readonly ReviewCall[]) {
	let longest: { call: ReviewCall; seconds: number } | undefined;
	for (const call of calls) {
		const asked = asDate(call.askedAt);
		const until = asDate(call.startedAt) ?? asDate(call.endedAt);
		if (asked === undefined || until === undefined) {
			continue;
		}
		const seconds = (until.getTime() - asked.getTime()) / 1000;
		if (seconds >= 1 && seconds > (longest?.seconds ?? 0)) {
			longest = { call, seconds };
		}
	}
	return longest;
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
