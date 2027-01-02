import type { ReviewDetail, RunEvent, RunSummary } from "@/api/types.gen";
import type { Outcome } from "@/domain/reviews/outcome-defs";
import { runReason, outcome } from "@/domain/reviews/run-state";
import {
	CHECKS_STEP,
	findStep,
	namedStep,
	type RunNode,
} from "@/modules/reviews/workflows/shared/workflow-graph";

export interface WorkSpan {
	work?: { start: number; end: number }[];
	start: number;
	end?: number;
	state: string;
}
export interface PracticeRun {
	parts?: number;
	/** Parts that ended without an answer. */
	unanswered?: number;
	id: string;
	name: string;
	outcome?: Outcome;
	reason?: string;
	span?: WorkSpan;
	state?: string;
}
export function practiceState(closure: string, span?: WorkSpan) {
	if (closure === "unchecked" || closure === "partial") {
		return "failed";
	}
	if (closure === "check" || closure === "checked") {
		return span?.state === "reused" ? "reused" : "finished";
	}
	// A finished or failed step does not end the check. Only its recorded closure does.
	if (closure === "open" && (span?.state === "finished" || span?.state === "failed")) {
		return "running";
	}
	return span?.state;
}

// A pending model reservation spans more than the call. Use dispatch and settlement for the dark intervals.
function workIntervals(events: readonly RunEvent[]) {
	const intervals = events.flatMap((event) =>
		event.attempts.flatMap((call) => {
			const start = call.dispatchedAt?.getTime();
			const end = call.endedAt?.getTime();
			return start !== undefined && end !== undefined && start < end ? [{ start, end }] : [];
		}),
	);
	if (intervals.length === 0) {
		return;
	}
	const merged: typeof intervals = [];
	for (const current of intervals.sort((a, b) => a.start - b.start)) {
		const previous = merged.at(-1);
		if (previous && current.start <= previous.end) {
			previous.end = Math.max(previous.end, current.end);
		} else {
			merged.push(current);
		}
	}
	return merged;
}

function spans(events: readonly RunEvent[]) {
	const paths = new Map<string, WorkSpan>();
	for (const event of events) {
		if (event.kind !== "progress" || event.at == null || event.state == null) {
			continue;
		}
		const key = JSON.stringify(event.path);
		const start = paths.get(key)?.start ?? event.at.getTime();
		const { state } = event;
		const end = ["running", "waiting", "queued"].includes(state) ? undefined : event.at.getTime();
		paths.set(key, { start, end, state });
	}
	const items = [...paths.values()];
	if (items.length === 0) {
		return;
	}
	let start = Infinity;
	let end = 0;
	for (const item of items) {
		start = Math.min(start, item.start);
		end = Math.max(end, item.end ?? Infinity);
	}
	const state =
		items.find((item) => item.state === "failed") ??
		items.find((item) => item.end === undefined) ??
		items.at(-1);
	return {
		start,
		end: Number.isFinite(end) ? end : undefined,
		state: state?.state ?? "unknown",
		work: workIntervals(events),
	};
}

export function stepHistory(events: readonly RunEvent[]) {
	const byStep = new Map<string, RunEvent[]>();
	for (const event of events) {
		if (event.node != null) {
			const list = byStep.get(event.node) ?? [];
			list.push(event);
			byStep.set(event.node, list);
		}
	}
	const steps = new Map<string, WorkSpan>();
	for (const [key, list] of byStep) {
		const span = spans(list);
		if (span) {
			steps.set(key, span);
		}
	}
	return { steps, byStep };
}
export function runHistory(
	run: RunSummary,
	review: {
		outcomes: ReviewDetail["outcomes"];
		practices?: Pick<ReviewDetail["practices"][number], "practiceVersionId" | "practiceName">[];
	},
	events: readonly RunEvent[],
	nodes: RunNode[],
) {
	const targets = review.outcomes.filter((item) => item.run === run.run);
	const ids = new Set(targets.map((item) => item.target));
	const names = new Map(
		review.practices?.map((item) => [item.practiceVersionId, item.practiceName]),
	);
	const expected = events.find(
		(event) =>
			event.kind === "expected" &&
			event.path.length > 0 &&
			event.ids.length === ids.size &&
			event.ids.every((id) => ids.has(id)),
	);
	// The journal names the step that holds the checks only when the run reaches it. Until then, and in a run that
	// ended before it, the workflow names it.
	const group = expected?.path.at(-2) ?? (ids.size > 0 ? CHECKS_STEP : undefined);
	const byTarget = new Map<string, RunEvent[]>();
	const outside: RunEvent[] = [];
	for (const event of events) {
		if (expected && expected.path.every((part, index) => event.path[index] === part)) {
			const id = event.path[expected.path.length];
			if (id !== undefined && ids.has(id)) {
				const list = byTarget.get(id) ?? [];
				list.push(event);
				byTarget.set(id, list);
				continue;
			}
			if (event.path.length === expected.path.length) {
				continue;
			}
		}
		outside.push(event);
	}
	const practices = targets.map((target): PracticeRun => {
		const list = byTarget.get(target.target) ?? [];
		const parts = list.find((event) => event.kind === "expected" && event.path.at(-2) === "parts");
		const answered = list.find(
			(event) => event.counts !== undefined && event.path.join("/") === parts?.path.join("/"),
		);
		const span = spans(list);
		const recent = [...list].reverse();
		const failed = recent.find((event) => event.state === "failed");
		const last = failed ?? recent.find((event) => event.detailId !== undefined);
		const node = last?.node === undefined ? undefined : findStep(nodes, last.node);
		const state = practiceState(target.state, span);
		const verdict = outcome(target.verdict);
		// One part can fail while the others establish the result. Its failure does not explain the result.
		const reason =
			verdict === undefined && state === "failed"
				? runReason(target.reason ?? failed?.reason)
				: undefined;
		const failedStep = node && namedStep(node);
		return {
			id: target.target,
			parts: parts?.ids.length,
			unanswered: answered?.counts?.failed,
			name: target.practiceName ?? names.get(String(target.practiceVersionId)) ?? "Practice",
			outcome: verdict,
			state,
			reason:
				reason !== undefined && failedStep !== undefined ? `${failedStep} · ${reason}` : reason,
			span,
		};
	});
	function contains(sequence: RunNode[]): boolean {
		return sequence.some(
			(node) =>
				(node.id !== undefined && node.id === group) ||
				contains(node.body) ||
				contains(node.otherwise ?? []),
		);
	}
	const shown = contains(nodes);
	// The practices already hold the steps inside the group. Without a graph those steps have no name.
	const { steps, byStep } = stepHistory(shown || nodes.length === 0 ? outside : events);
	return { steps, practices, group: shown ? group : undefined, byStep, byTarget };
}
