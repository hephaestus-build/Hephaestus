import { CircleAlertIcon, LoaderCircleIcon } from "lucide-react";
import type { ReactNode } from "react";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";

import { useMediaQuery } from "@/hooks/use-media-query";
import { durationText } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import { runState } from "./run-history";
import {
	comparePractices,
	interval,
	stepName,
	type RunNode,
	type WorkSpan,
	type PracticeRun,
} from "./workflow-graph";

const recordedLabels = new Map([
	["source", "Read sources"],
	["judge", "Check the practice"],
]);
export interface RunPageProps {
	title: string;
	workflow: ReactNode;
	graph?: { name: string; sequence: RunNode[] };
	embedded?: boolean;
	state: string;
	reason?: string;
	axis?: { start: number; end: number };
	cost?: number;
	tokens?: number;
	steps: ReadonlyMap<string, WorkSpan>;
	practices: readonly PracticeRun[];
	group?: string;
	selected?: { kind: "practice" | "step"; id: string; content: ReactNode };
	onOpen: (item?: { kind: "practice" | "step"; id: string }) => void;
}

function Timing({ span, axis }: { span?: WorkSpan; axis: RunPageProps["axis"] }) {
	if (!span || !axis) {
		return null;
	}
	const position = interval(span, axis);
	if (!position) {
		return null;
	}
	const active = span.work ?? [];
	const modelMs = active.reduce((total, part) => total + part.end - part.start, 0);
	const total = (span.end ?? axis.end) - span.start;
	const color =
		span.state === "running" ? "bg-foreground motion-safe:animate-pulse" : "bg-muted-foreground";
	const label =
		active.length > 0
			? `${durationText(modelMs / 1000)} with the model, ${durationText((total - modelMs) / 1000)} reading and waiting`
			: durationText(total / 1000);
	return (
		<div title={label} className="flex items-center gap-2 text-xs tabular-nums">
			<div aria-hidden className="relative h-2 flex-1 rounded-xs bg-muted">
				<div
					className={`absolute left-(--at) h-full w-(--width) min-w-px rounded-xs ${span.state === "running" ? color : "bg-muted-foreground/30"}`}
					style={{ "--at": position.left, "--width": position.width }}
				/>
				{active.map((part) => {
					const slice = interval({ ...part, state: "finished" }, axis);
					return (
						slice && (
							<div
								key={part.start}
								className="absolute left-(--at) h-full w-(--width) min-w-px rounded-xs bg-foreground"
								style={{ "--at": slice.left, "--width": slice.width }}
							/>
						)
					);
				})}
			</div>
			<span className="w-14 text-end" aria-label={label}>
				{durationText(total / 1000)}
			</span>
		</div>
	);
}

function State({ state }: { state: string }) {
	if (state === "running") {
		return (
			<span className="inline-flex items-center gap-1">
				<LoaderCircleIcon aria-hidden className="size-3 motion-safe:animate-spin" />
				Running
			</span>
		);
	}
	if (state === "failed") {
		return (
			<span className="inline-flex items-center gap-1 text-destructive">
				<CircleAlertIcon aria-hidden className="size-3" />
				Failed
			</span>
		);
	}
	return runState(state);
}

export function RunPage({
	embedded,
	title,
	workflow,
	graph,
	axis,
	cost,
	tokens,
	steps,
	practices,
	group,
	selected,
	onOpen,
	state,
	reason,
}: RunPageProps) {
	const wide = useMediaQuery("(min-width: 64rem)");
	const ordered = [...practices].sort(comparePractices);
	const failed = ordered.filter((item) => (item.state ?? item.span?.state) === "failed");
	const finished = ordered.filter((item) => item.outcome !== undefined).length;
	const active = ordered.filter((item) => (item.state ?? item.span?.state) === "running").length;
	const totals = (
		<span>
			Check practices · {finished} of {ordered.length} with a result
			{active > 0 && ` · ${active} running`}
		</span>
	);
	const panel = selected && (
		<aside
			data-agent-hidden=""
			className="min-w-0 space-y-3 rounded-lg border p-4 text-sm wrap-anywhere lg:sticky lg:top-4 lg:max-h-[80vh] lg:overflow-auto"
		>
			{selected.content}
			<Button variant="outline" onClick={() => onOpen()}>
				Close details
			</Button>
		</aside>
	);

	function row(
		kind: "practice" | "step",
		id: string,
		name: string,
		span?: WorkSpan,
		practice?: PracticeRun,
	) {
		const rowState = practice?.state ?? span?.state;
		const current = selected?.kind === kind && selected.id === id;
		return (
			<div key={id} className="space-y-2 py-2">
				<div className="grid items-center gap-1 sm:grid-cols-[minmax(0,1fr)_12rem]">
					<div className="flex min-w-0 flex-wrap items-center gap-2">
						<Button
							variant="ghost"
							size="inline"
							className="text-left whitespace-normal"
							onClick={() => onOpen(current ? undefined : { kind, id })}
						>
							{name}
						</Button>
						{practice?.outcome && (
							<StatusBadge def={definitionFor(OUTCOME_DEFS, practice.outcome)} />
						)}
						{practice?.parts !== undefined && practice.parts > 1 && (
							<span className="text-muted-foreground">
								{practice.parts} parts
								{practice.unanswered !== undefined && practice.unanswered > 0 && (
									<> · {practice.unanswered} without an answer</>
								)}
							</span>
						)}
						{rowState !== undefined &&
							(!practice?.outcome || rowState !== "finished") &&
							(practice && rowState === "failed" && !practice.outcome ? (
								<span className="text-destructive">Without a result</span>
							) : (
								<State state={rowState} />
							))}
					</div>
					<Timing span={span} axis={axis} />
				</div>
				{practice?.stages && practice.stages.length > 0 && (
					<p className="text-xs text-muted-foreground">{practice.stages.join(" · ")}</p>
				)}
				{practice?.reason !== undefined && (
					<p className="text-muted-foreground">{practice.reason}</p>
				)}
				{!wide && current && panel}
			</div>
		);
	}
	function practiceRow(item: PracticeRun) {
		return row("practice", item.id, item.name, item.span, item);
	}
	const list = <div className="divide-y border-s ps-3">{ordered.map(practiceRow)}</div>;
	function tree(nodes: RunNode[]): ReactNode {
		return (
			<ol>
				{nodes.map((node, index) => {
					const span = node.id === undefined ? undefined : steps.get(node.id);
					if (node.kind === "loop") {
						return <li key={index}>{tree(node.body)}</li>;
					}
					const isGroup = node.id !== undefined && node.id === group && ordered.length > 0;
					return (
						<li key={node.id ?? `${node.kind}-${index}`} className="border-s ps-2">
							{!isGroup &&
								(node.id !== undefined && span ? (
									row("step", node.id, stepName(node), span)
								) : (
									<p className="py-2 font-medium">{stepName(node)}</p>
								))}
							{isGroup && ordered.length > 0 && (
								<div>
									{totals}
									{list}
								</div>
							)}
							{!isGroup && node.body.length > 0 && tree(node.body)}
							{node.otherwise && node.otherwise.length > 0 && (
								<>
									<p>Otherwise</p>
									{tree(node.otherwise)}
								</>
							)}
						</li>
					);
				})}
			</ol>
		);
	}
	if (embedded === true && selected) {
		return (
			<section className="space-y-3">
				<Button variant="ghost" onClick={() => onOpen()}>
					Back to review
				</Button>
				{selected.content}
			</section>
		);
	}
	const content = (
		<>
			<div className="space-y-3 border-y py-4 text-sm">
				<div className="flex flex-wrap gap-2">
					<strong>
						{failed.length > 0 && failed.length === ordered.length ? "Failed" : state}
					</strong>
					{axis && (
						<span>
							{durationText((axis.end - axis.start) / 1000)}
							{cost === undefined ? " · Price unavailable" : <> · {formatCostUsd(cost)}</>}
							{tokens !== undefined && tokens > 0 && <> · {tokens.toLocaleString()} tokens</>}
						</span>
					)}
				</div>
				{reason !== undefined && !failed.some((item) => item.reason === reason) && <p>{reason}</p>}
				{ordered.some((item) => item.span?.work) && (
					<div className="flex flex-wrap gap-4 text-xs text-muted-foreground">
						<span className="inline-flex items-center gap-1.5">
							<span className="h-2 w-4 rounded-xs bg-muted-foreground/30" />
							Reading and waiting
						</span>
						<span className="inline-flex items-center gap-1.5">
							<span className="h-2 w-4 rounded-xs bg-foreground" />
							Model working
						</span>
					</div>
				)}
			</div>
			<div
				className={
					selected ? "grid items-start gap-5 lg:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]" : "grid"
				}
			>
				<div className="min-w-0 space-y-3 text-sm wrap-anywhere">
					{graph && tree(graph.sequence)}
					{group === undefined && ordered.length > 0 && (
						<>
							{totals}
							{list}
						</>
					)}
					{!graph &&
						[...steps].map(([id, span]) => row("step", id, recordedLabels.get(id) ?? id, span))}
					{!graph && steps.size === 0 && ordered.length === 0 && (
						<p>Workflow steps are unavailable.</p>
					)}
				</div>
				{wide && panel}
			</div>
		</>
	);
	return embedded === true ? (
		<section className="space-y-3">
			{workflow}
			{content}
		</section>
	) : (
		<PageLayout>
			<PageHeader title={title} description={workflow} />
			{content}
		</PageLayout>
	);
}
