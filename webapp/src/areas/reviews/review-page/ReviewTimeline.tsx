import type { ReviewStep } from "@/api/types.gen";
import type { Call } from "@/areas/reviews/admin/practice-reviews/review-call-types";
import { callTree, type CallNode } from "@/areas/reviews/admin/practice-reviews/review-calls";
import {
	firstFailedStep,
	reviewDuration,
	stepTree,
	type ReviewStepNode,
} from "@/areas/reviews/admin/practice-reviews/review-steps";
import { Button } from "@/components/ui/button";
import { Waterfall, type WaterfallData } from "@/components/ui/waterfall";
import { useNow } from "@/hooks/use-now";
import { formatNumber } from "@/lib/numbers";

import { ReviewBreakdown } from "./ReviewBreakdown";

interface ReviewTimelineProps {
	practiceNames?: Readonly<Record<string, string>>;
	createdAt: Date;
	calls?: readonly Call[];
	steps?: readonly ReviewStep[];
	selected?: string;
	onSelect: (id: string | undefined) => void;
}

export function firstReviewFailure(
	calls: ReviewTimelineProps["calls"],
	steps: ReviewTimelineProps["steps"],
) {
	if (calls !== undefined && calls.length > 0) {
		return calls
			.filter((call) => call.status === "FAILED")
			.sort((a, b) => Date.parse(a.endedAt ?? a.askedAt) - Date.parse(b.endedAt ?? b.askedAt))[0]
			?.id;
	}
	return firstFailedStep(steps ?? [])?.id;
}

type Span = WaterfallData[number];

function interval(start: number, end: number, origin: number) {
	return { start: start - origin, duration: Math.max(0, end - start) };
}

function callState(call: Call): string | undefined {
	if (call.status === "FAILED") {
		return "Failed";
	}
	if (call.status === "STOPPED") {
		return "Stopped";
	}
	if (call.status === "RUNNING") {
		return call.startedAt === undefined ? "Waiting" : "Running";
	}
	return undefined;
}

function callSpan({ call, phases }: CallNode, origin: number, now: number): Span {
	const asked = Date.parse(call.askedAt);
	const start = call.startedAt === undefined ? asked : Date.parse(call.startedAt);
	const fallback = call.status === "RUNNING" ? now : start;
	const end = call.endedAt === undefined ? fallback : Date.parse(call.endedAt);
	const title = call.label ?? ("workflow" in call.asked ? call.asked.workflow : "Agent");
	const children: Span[] = [];
	for (const [phase, group] of phases) {
		const rows = group.map((node) => callSpan(node, origin, now));
		if (phase === undefined || phase.length === 0 || rows.length < 2) {
			children.push(...rows);
			continue;
		}
		const first = Math.min(...rows.map((row) => row.start));
		const last = Math.max(...rows.map((row) => row.start + row.duration));
		const failures = group.filter((node) => node.call.status === "FAILED").length;
		children.push({
			value: JSON.stringify([call.id, phase]),
			label: failures ? `${phase} · ${failures} failed` : phase,
			start: first,
			duration: last - first,
			children: rows,
		});
	}
	return {
		value: call.id,
		label: [
			title,
			callState(call),
			start > asked ? `Waited ${reviewDuration(start - asked)}` : undefined,
		]
			.filter(Boolean)
			.join(" · "),
		...interval(start, end, origin),
		children,
	};
}

function stepSpan({ step, children }: ReviewStepNode, origin: number, now: number): Span {
	const start = step.startedAt.getTime();
	const end = step.endedAt?.getTime() ?? (step.state === "RUNNING" ? now : start);
	return {
		value: step.id,
		label: [
			step.label ?? step.practice?.name ?? step.name,
			step.attempt > 0 ? `Attempt ${step.attempt + 1}` : undefined,
			step.state === "FAILED" ? "Failed" : undefined,
		]
			.filter(Boolean)
			.join(" · "),
		...interval(start, end, origin),
		children: children.map((node) => stepSpan(node, origin, now)),
	};
}

function openBranches(
	rows: WaterfallData,
	selected: string | undefined,
	expanded: string[],
	compact: boolean,
): boolean {
	let found = false;
	for (const row of rows) {
		const contains =
			row.children !== undefined && openBranches(row.children, selected, expanded, compact);
		if (
			contains ||
			(!compact && row.children && row.children.length > 0 && row.children.length <= 10)
		) {
			expanded.push(row.value);
		}
		if (contains || row.value === selected) {
			found = true;
		}
	}
	return found;
}

/** All branches share the request clock. Parallel work must not add to the elapsed time. */
export function ReviewTimeline({
	createdAt,
	practiceNames,
	calls,
	steps,
	selected,
	onSelect,
}: ReviewTimelineProps) {
	const now = useNow();
	const origin = createdAt.getTime();
	const items =
		calls !== undefined && calls.length > 0
			? callTree(calls).map((node) => callSpan(node, origin, now))
			: stepTree(steps ?? []).map((node) => stepSpan(node, origin, now));
	const end = Math.max(...items.map((row) => row.start + row.duration));
	if (!Number.isFinite(end) || end <= 0) {
		return null;
	}
	const failure = firstReviewFailure(calls, steps);
	const expanded: string[] = [];
	const compact = (calls?.length ?? steps?.length ?? 0) > 40;
	openBranches(items, selected, expanded, compact);
	if (compact) {
		for (const item of items) {
			if ((item.children?.length ?? 0) > 0 && !expanded.includes(item.value)) {
				expanded.push(item.value);
			}
		}
	}
	return (
		<div className="min-w-0 space-y-4">
			{failure !== undefined && failure !== selected && (
				<Button variant="outline" size="sm" onClick={() => onSelect(failure)}>
					First failure
				</Button>
			)}
			<Waterfall
				key={selected === failure && failure !== undefined ? failure : "timeline"}
				aria-label="Review timeline"
				items={items}
				range={[0, end]}
				rowLabel="Step"
				format={reviewDuration}
				formatTick={(time) => {
					if (time === 0) {
						return "0";
					}
					return end < 1000 ? `${formatNumber(time)} ms` : `${formatNumber(time / 1000)} s`;
				}}
				defaultExpanded={expanded}
				value={selected ?? null}
				onValueChange={(id) => {
					if (
						id === null ||
						calls?.some((call) => call.id === id) === true ||
						steps?.some((step) => step.id === id) === true
					) {
						onSelect(id ?? undefined);
					}
				}}
			/>
			<ReviewBreakdown
				steps={steps}
				calls={calls}
				practiceNames={practiceNames}
				now={now}
				onSelect={onSelect}
			/>
		</div>
	);
}
