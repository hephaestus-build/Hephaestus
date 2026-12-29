import { useEffect, useRef, useState } from "react";
import type { ReviewCall, Workflow } from "@/api/types.gen";
import { reviewDuration } from "@/areas/reviews/admin/practice-reviews/review-calls";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Waterfall } from "@/components/ui/waterfall";
import { useNow } from "@/hooks/use-now";
import { formatNumber } from "@/lib/numbers";

import { branchView, firstReviewFailure, timelineData, type ReviewClock } from "./review-timeline";
import { ReviewBreakdown } from "./ReviewBreakdown";

export { firstReviewFailure } from "./review-timeline";

interface ReviewTimelineProps extends ReviewClock {
	practiceNames?: Readonly<Record<string, string>>;
	calls: readonly ReviewCall[];
	workflows?: readonly Workflow[];
	selected?: string;
	onSelect: (id: string | undefined) => void;
}

/** All branches share the request clock. Parallel work must not add to the elapsed time. */
export function ReviewTimeline({
	practiceNames,
	calls,
	workflows,
	selected,
	onSelect,
	...clock
}: ReviewTimelineProps) {
	const now = useNow();
	const viewport = useRef<HTMLDivElement>(null);
	const [search, setSearch] = useState("");
	const [tree, setTree] = useState<{ selected?: string; query: string; expanded: string[] }>();
	const {
		roots,
		spans,
		agents,
		queue,
		elapsed,
		end,
		slowest,
		longestMs,
		longestWait,
		longestWaitMs,
	} = timelineData(calls, workflows ?? [], clock, now);
	const query = calls.length > 8 ? search.trim().toLowerCase() : "";
	const byId = new Map(calls.map((call) => [call.id, call]));
	const matches =
		query === ""
			? undefined
			: new Set(
					calls
						.filter((call) =>
							[
								spans.get(call.id)?.label,
								call.phase,
								call.modelName,
								...call.practiceSlugs.map((slug) => practiceNames?.[slug] ?? slug),
							].some((text) => text?.toLowerCase().includes(query) === true),
						)
						.map((call) => call.id),
				);
	const { items, expand, branches } = branchView(roots, selected, matches, calls.length > 40);
	const expanded =
		tree && tree.selected === selected && tree.query === query ? tree.expanded : expand;
	const failure = firstReviewFailure(calls);
	const shown = new Set(expanded);
	const allExpanded = branches.every((id) => shown.has(id));
	function jump(id: string) {
		setSearch("");
		setTree(undefined);
		onSelect(id);
	}
	// A deep link must reveal its row without scrolling the surrounding review.
	useEffect(() => {
		if (selected === undefined || query !== "") {
			return;
		}
		const box = viewport.current;
		const target = box?.querySelector('[role="row"][aria-selected="true"]');
		if (!box || !target) {
			return;
		}
		const offset = target.getBoundingClientRect().top - box.getBoundingClientRect().top;
		if (offset < 40 || offset + target.clientHeight > box.clientHeight) {
			box.scrollTop += offset - box.clientHeight / 2;
		}
	}, [selected, query]);
	if (calls.length === 0 || !Number.isFinite(end) || end <= 0) {
		return null;
	}
	return (
		<div className="min-w-0 space-y-3">
			<dl className="flex flex-wrap gap-x-6 gap-y-2 text-sm tabular-nums [&_dd]:font-medium [&_dt]:text-muted-foreground">
				{elapsed !== undefined && (
					<div>
						<dt>Review time</dt>
						<dd>{reviewDuration(elapsed)}</dd>
					</div>
				)}
				{queue !== undefined && (
					<div>
						<dt>Wait to start</dt>
						<dd>{reviewDuration(queue)}</dd>
					</div>
				)}
				<div>
					<dt>Workflows</dt>
					<dd>{formatNumber(calls.length - agents.length)}</dd>
				</div>
				<div>
					<dt>Agent calls</dt>
					<dd>{formatNumber(agents.length)}</dd>
				</div>
				{failure !== undefined && (
					<div>
						<dt>Failed steps</dt>
						<dd className="text-destructive">
							{formatNumber(calls.filter((call) => call.state === "FAILED").length)}
						</dd>
					</div>
				)}
			</dl>
			<div className="flex flex-wrap items-center gap-2">
				{calls.length > 8 && (
					<div className="min-w-0 flex-1 basis-52 sm:max-w-xs">
						<Input
							type="search"
							aria-label="Find a step"
							placeholder="Find a step, practice or model"
							value={search}
							onValueChange={setSearch}
						/>
					</div>
				)}
				{branches.length > 0 && (
					<Button
						variant="outline"
						size="sm"
						onClick={() => setTree({ selected, query, expanded: allExpanded ? [] : branches })}
					>
						{allExpanded ? "Collapse all" : "Expand all"}
					</Button>
				)}
				{failure !== undefined && failure !== selected && (
					<Button variant="outline" size="sm" onClick={() => jump(failure)}>
						First failure
					</Button>
				)}
				{agents.length > 1 && slowest && (
					<Button variant="quiet" size="sm" onClick={() => jump(slowest.id)}>
						Longest agent call <span className="tabular-nums">{reviewDuration(longestMs)}</span>
					</Button>
				)}
				{agents.length > 1 && longestWait && (
					<Button variant="quiet" size="sm" onClick={() => jump(longestWait.id)}>
						Longest agent wait <span className="tabular-nums">{reviewDuration(longestWaitMs)}</span>
					</Button>
				)}
			</div>
			{matches && (
				<p role="status" className="text-sm text-muted-foreground">
					{matches.size === 1 ? "1 matching step" : `${formatNumber(matches.size)} matching steps`}
				</p>
			)}
			{calls.some((call) => call.startedAt === null || call.startedAt > call.askedAt) && (
				<div className="flex items-center gap-4 text-xs text-muted-foreground">
					<span className="inline-flex items-center gap-1.5">
						<span aria-hidden className="h-1 w-5 rounded-xs bg-warning" />
						Waiting
					</span>
					<span className="inline-flex items-center gap-1.5">
						<span aria-hidden className="h-2 w-5 rounded-xs bg-muted-foreground" />
						Execution
					</span>
				</div>
			)}
			<div className="max-h-[50vh] overflow-y-auto" ref={viewport}>
				{items.length > 0 && (
					<Waterfall
						aria-label="Review timeline"
						items={items}
						range={[0, end]}
						rowLabel="Step"
						format={reviewDuration}
						getWaitStart={(id) => {
							const call = byId.get(id);
							return call?.startedAt
								? call.askedAt.getTime() - clock.createdAt.getTime()
								: undefined;
						}}
						getBarTone={(id) => {
							const call = byId.get(id);
							const state = call?.state;
							if (state === "RUNNING" && call?.startedAt === null) {
								return "warning";
							}
							if (state === "FAILED") {
								return "destructive";
							}
							return state === "RUNNING" ? "highlight" : undefined;
						}}
						formatTick={(time) => {
							if (time === 0) {
								return "0";
							}
							return end < 1000 ? `${formatNumber(time)} ms` : `${formatNumber(time / 1000)} s`;
						}}
						expanded={expanded}
						onExpandedChange={(next) => setTree({ selected, query, expanded: next })}
						value={selected !== undefined && (!matches || matches.has(selected)) ? selected : null}
						onValueChange={(id, details) => {
							if (id === null || byId.has(id)) {
								setTree({ selected: id ?? undefined, query, expanded });
								onSelect(id ?? undefined);
							} else {
								details.cancel();
								setTree({
									selected,
									query,
									expanded: expanded.includes(id)
										? expanded.filter((entry) => entry !== id)
										: [...expanded, id],
								});
							}
						}}
					/>
				)}
			</div>
			<ReviewBreakdown
				calls={calls}
				practiceNames={practiceNames}
				now={clock.completedAt?.getTime() ?? now}
				onSelect={jump}
			/>
		</div>
	);
}
