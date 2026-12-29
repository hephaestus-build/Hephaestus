import type { ReviewCall, Workflow } from "@/api/types.gen";
import {
	callTree,
	reviewDuration,
	type CallNode,
} from "@/areas/reviews/admin/practice-reviews/review-calls";
import { REVIEW_CALL_STATE_DEFS, WAITING_CALL } from "@/areas/reviews/vocabulary/review-call-defs";
import { definitionFor } from "@/components/patterns/status/status-def";
import type { WaterfallData } from "@/components/ui/waterfall";

type Span = WaterfallData[number];

export function firstReviewFailure(calls: readonly ReviewCall[]) {
	const failed = calls.filter((call) => call.state === "FAILED");
	return failed.sort(
		(a, b) =>
			(a.endedAt ?? a.askedAt).getTime() - (b.endedAt ?? b.askedAt).getTime() ||
			Number(a.kind === "WORKFLOW") - Number(b.kind === "WORKFLOW"),
	)[0]?.id;
}

export interface ReviewClock {
	createdAt: Date;
	completedAt?: Date | null;
	firstStartedAt?: Date | null;
	active?: boolean;
}

export function timelineData(
	calls: readonly ReviewCall[],
	workflows: readonly Workflow[],
	clock: ReviewClock,
	now: number,
) {
	const origin = clock.createdAt.getTime();
	const finish = clock.completedAt?.getTime() ?? (clock.active === true ? now : undefined);
	const names = new Map(workflows.map(({ name, meta }) => [name, meta.name]));
	const spans = new Map<string, Span>();
	const agents = calls.filter((call) => call.kind === "AGENT");
	let slowest: ReviewCall | undefined;
	let longestWait: ReviewCall | undefined;
	let longestMs = 0;
	let longestWaitMs = 0;

	function nest({ call, phases }: CallNode, parentPhase?: string): Span {
		const asked = call.askedAt.getTime();
		const start = call.startedAt?.getTime();
		const end =
			call.endedAt?.getTime() ??
			(call.state === "RUNNING" ? (clock.completedAt?.getTime() ?? now) : undefined);
		const wait = Math.max(0, (start ?? end ?? asked) - asked);
		const duration = Math.max(0, (end ?? start ?? asked) - (start ?? asked));
		if (call.kind === "AGENT") {
			if (start !== undefined && duration > longestMs) {
				longestMs = duration;
				slowest = call;
			}
			if (wait > longestWaitMs) {
				longestWaitMs = wait;
				longestWait = call;
			}
		}
		const children: Span[] = [];
		for (const [phase, group] of phases) {
			const rows = group.map((node) =>
				nest(node, group.length === 1 ? (phase ?? undefined) : undefined),
			);
			if (phase === null || phase === "" || rows.length < 2) {
				children.push(...rows);
				continue;
			}
			const first = Math.min(...rows.map((row) => row.start));
			const last = Math.max(...rows.map((row) => row.start + row.duration));
			const failures = group.filter((node) => node.call.state === "FAILED").length;
			children.push({
				value: JSON.stringify([call.id, phase]),
				label: failures ? `${phase} · ${failures} failed` : phase,
				start: first,
				duration: last - first,
				children: rows,
			});
		}
		const workflow =
			call.kind === "WORKFLOW" && call.label !== null ? names.get(call.label) : undefined;
		const title =
			workflow ?? call.label ?? call.phase ?? (call.kind === "WORKFLOW" ? "Workflow" : "Agent");
		const state =
			call.state === "RUNNING" && start === undefined
				? WAITING_CALL.label
				: definitionFor(REVIEW_CALL_STATE_DEFS, call.state).label;
		const span = {
			value: call.id,
			label: [
				parentPhase === title ? undefined : parentPhase,
				title,
				call.state === "SUCCEEDED" ? undefined : state,
				call.attempt !== null && call.attempt > 0 ? `Attempt ${call.attempt + 1}` : undefined,
				start !== undefined && wait > 0 ? `Waited ${reviewDuration(wait)}` : undefined,
			]
				.filter(Boolean)
				.join(" · "),
			start: (start ?? asked) - origin,
			duration,
			children,
		};
		spans.set(call.id, span);
		return span;
	}
	const roots = callTree(calls).map((node) => nest(node));
	const elapsed = finish === undefined ? undefined : Math.max(0, finish - origin);
	const end = Math.max(
		elapsed ?? 0,
		...Array.from(spans.values(), (row) => row.start + row.duration),
	);
	const wait = clock.firstStartedAt?.getTime();
	const queue = wait === undefined ? undefined : Math.max(0, wait - origin);
	return {
		roots,
		spans,
		agents,
		elapsed,
		end,
		queue,
		slowest,
		longestMs,
		longestWait,
		longestWaitMs,
	};
}

// A matching child must keep its path, even when its parent is collapsed.
export function branchView(
	rows: WaterfallData,
	selected: string | undefined,
	matches: Set<string> | undefined,
	compact: boolean,
) {
	const expand: string[] = [];
	const branches: string[] = [];
	function visit(items: WaterfallData, depth: number) {
		const visible: Span[] = [];
		let contains = false;
		for (const item of items) {
			const nested = visit(item.children ?? [], depth + 1);
			if (matches && !matches.has(item.value) && nested.visible.length === 0) {
				continue;
			}
			if (nested.visible.length > 0) {
				branches.push(item.value);
				if (matches || nested.contains || depth === 0 || !compact) {
					expand.push(item.value);
				}
			}
			if (nested.contains || selected === item.value) {
				contains = true;
			}
			visible.push(matches ? { ...item, children: nested.visible } : item);
		}
		return { visible, contains };
	}
	return { items: visit(rows, 0).visible, expand, branches };
}
