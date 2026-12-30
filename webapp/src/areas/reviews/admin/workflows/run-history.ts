import type { ReviewDetail, RunEvent, RunSummary } from "@/api/types.gen";
import type { Outcome } from "@/components/practice-vocabulary/outcome-defs";
import {
	findStep,
	namedStep,
	practiceState,
	type PracticeRun,
	type RunNode,
	type WorkSpan,
} from "./workflow-graph";

const labels = new Map([
	["queued", "Queued"],
	["waiting", "Waiting"],
	["running", "Running"],
	["failed", "Failed"],
	["finished", "Finished"],
	["ended", "Ended"],
	["blocked", "Blocked"],
	["canceled", "Canceled"],
	["notTaken", "Skipped"],
	["reused", "Reused"],
]);
export function runState(state: string) {
	return labels.get(state) ?? "Unknown";
}
const reasons = new Map([
	["INELIGIBLE", "The work did not qualify for this check."],
	["WITHHELD", "The information was withheld."],
	["SUPERSEDED", "Newer work replaced this check."],
	["UNSUPPORTED", "This source does not support the request."],
	["UNCERTAIN", "The provider could not confirm what happened."],
	["NO_RESULT", "The check ended without a result."],
	["DUPLICATE_RESULT", "The check returned more than one result."],
	["BAD_TARGET", "The answer referred to a different practice or item."],
	["CONTRADICTION", "The answer contradicted the evidence."],
	["TIME_LIMIT", "The time limit was reached."],
	["BUDGET_REACHED", "The budget limit was reached."],
	["WAIT_EXPIRED", "The wait ended before a reply arrived."],
	["BAD_QUOTE", "The quoted text did not match the source."],
	["WORKFLOW_FAILED", "The workflow could not finish this step."],
	["TOO_LONG", "The answer exceeded its length limit."],
	["INVALID_FIELD", "A field in the answer did not meet the requirements."],
	["INVALID_JSON", "The answer could not be read as JSON."],
	["INVALID_READ", "The read request was invalid."],
	["ANSWER_TOO_LONG", "The answer exceeded its length limit."],
	["UNAVAILABLE", "The source was unavailable."],
	["INCOMPLETE", "The read was incomplete."],
	["STOPPED", "The run was stopped."],
	["PROVIDER_FAILED", "The model provider could not complete the request."],
	["INVALID_ANSWER", "The answer did not meet the requirements."],
	["MODEL_UNBOUND", "The workflow needs a model."],
	["RESOURCE_LIMIT", "The workflow reached a resource limit."],
	["UNPROVEN_ABSENCE", "The search did not establish that the item was missing."],
	["EXPIRED", "The evidence expired."],
	["ERASED", "The evidence was removed."],
]);
export function runReason(reason: string | null | undefined) {
	return reason == null ? undefined : (reasons.get(reason) ?? "The reason is unavailable.");
}
/** A stored refusal holds a code, or the sentence that the model received. */
export function refusalReason(reason: string) {
	return reasons.get(reason) ?? reason;
}
export function outcome(value: string | null | undefined): Outcome | undefined {
	if (
		value === "MET" ||
		value === "NOT_MET" ||
		value === "COULD_NOT_DETERMINE" ||
		value === "DOES_NOT_APPLY"
	) {
		return value;
	}
	return undefined;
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
	const group = expected?.path.at(-2);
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
			stages: [
				...new Set(
					list.flatMap((event) => {
						if (
							event.kind !== "progress" ||
							event.node === undefined ||
							event.state === "notTaken"
						) {
							return [];
						}
						const step = findStep(nodes, event.node);
						const name = step && namedStep(step);
						return name !== undefined && step?.kind !== "each" && step?.kind !== "log"
							? [name]
							: [];
					}),
				),
			],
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
