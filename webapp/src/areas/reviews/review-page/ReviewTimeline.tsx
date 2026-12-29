import type { ReviewCall } from "@/api/types.gen";
import {
	callTree,
	reviewDuration,
	type CallNode,
} from "@/areas/reviews/admin/practice-reviews/review-calls";
import { Button } from "@/components/ui/button";
import { Waterfall, type WaterfallData } from "@/components/ui/waterfall";
import { useNow } from "@/hooks/use-now";
import { formatNumber } from "@/lib/numbers";

import { ReviewBreakdown } from "./ReviewBreakdown";

interface ReviewTimelineProps {
	practiceNames?: Readonly<Record<string, string>>;
	createdAt: Date;
	calls: readonly ReviewCall[];
	selected?: string;
	onSelect: (id: string | undefined) => void;
}

export function firstReviewFailure(calls: readonly ReviewCall[]) {
	const failed = calls.filter((call) => call.state === "FAILED");
	return failed.sort(
		(a, b) =>
			(a.endedAt ?? a.askedAt).getTime() - (b.endedAt ?? b.askedAt).getTime() ||
			Number(a.kind === "WORKFLOW") - Number(b.kind === "WORKFLOW"),
	)[0]?.id;
}

type Span = WaterfallData[number];

function interval(start: number, end: number, origin: number) {
	return { start: start - origin, duration: Math.max(0, end - start) };
}

function callState(call: ReviewCall): string | undefined {
	if (call.state === "FAILED") {
		return "Failed";
	}
	if (call.state === "STOPPED") {
		return "Stopped";
	}
	if (call.state === "RUNNING") {
		return call.startedAt === null ? "Waiting" : "Running";
	}
	return undefined;
}

function callSpan({ call, phases }: CallNode, origin: number, now: number): Span {
	const asked = call.askedAt.getTime();
	const start = call.startedAt?.getTime() ?? asked;
	const end = call.endedAt?.getTime() ?? (call.state === "RUNNING" ? now : start);
	const title = call.label ?? call.phase ?? (call.kind === "WORKFLOW" ? "Workflow" : "Agent");
	const children: Span[] = [];
	for (const [phase, group] of phases) {
		const rows = group.map((node) => callSpan(node, origin, now));
		if (phase === null || phase.length === 0 || rows.length < 2) {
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
	return {
		value: call.id,
		label: [
			title,
			call.attempt !== null && call.attempt > 0 ? `Attempt ${call.attempt + 1}` : undefined,
			callState(call),
			start > asked ? `Waited ${reviewDuration(start - asked)}` : undefined,
		]
			.filter(Boolean)
			.join(" · "),
		...interval(start, end, origin),
		children,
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
	selected,
	onSelect,
}: ReviewTimelineProps) {
	const now = useNow();
	const origin = createdAt.getTime();
	const items = callTree(calls).map((node) => callSpan(node, origin, now));
	const end = Math.max(...items.map((row) => row.start + row.duration));
	if (!Number.isFinite(end) || end <= 0) {
		return null;
	}
	const failure = firstReviewFailure(calls);
	const expanded: string[] = [];
	const compact = calls.length > 40;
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
				className="max-h-[50vh] overflow-y-auto"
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
					if (id === null || calls.some((call) => call.id === id)) {
						onSelect(id ?? undefined);
					}
				}}
			/>
			<ReviewBreakdown calls={calls} practiceNames={practiceNames} now={now} onSelect={onSelect} />
		</div>
	);
}
