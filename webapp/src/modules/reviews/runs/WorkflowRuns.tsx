import type { ReactNode } from "react";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { Waterfall, type WaterfallSpan } from "@/components/ui/waterfall";
import { exactDurationText } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import { firstFailure, longestWait, type StepInRun } from "./run-times";
import {
	isOpen,
	type LiveReviewData,
	type RunStep,
	type Selection,
	spanSeconds,
	type StepState,
	type WorkflowRun,
} from "./shared/live-review";
import { costText, StateIcon, STEP_STATE_DEFS } from "./shared/live-review-defs";

const TONE: Partial<Record<StepState, WaterfallSpan["tone"]>> = { failed: "destructive" };

function spanOf(
	value: string,
	step: Pick<RunStep, "name" | "state" | "span" | "note" | "reason">,
	axis: { start: number; end: number },
	children: WaterfallSpan[] | undefined,
): WaterfallSpan {
	const { span, state } = step;
	const end = span?.end ?? axis.end;
	// A step that is not `finished` says so in words: the bar alone cannot.
	const words = [
		state === "finished" || state === "running"
			? undefined
			: definitionFor(STEP_STATE_DEFS, state).label,
		step.note,
	].filter((part) => part !== undefined);
	return {
		value,
		label: step.name,
		icon: <StateIcon state={state} className="size-3.5" />,
		note: words.length > 0 ? words.join(" · ") : undefined,
		tone: TONE[state],
		running: span !== undefined && span.end === undefined && isOpen(state),
		pending: span === undefined,
		// The axis counts from the start of the review, so a tick is a time since then, not a date.
		start: (span?.start ?? axis.start) - axis.start,
		duration: span ? Math.max(0, end - span.start) : 0,
		segments: span?.model?.map((part) => ({
			start: part.start - axis.start,
			duration: part.end - part.start,
		})),
		children,
	};
}

function stepSpans(
	run: WorkflowRun,
	steps: readonly RunStep[],
	axis: { start: number; end: number },
): WaterfallSpan[] {
	return steps.map((step) =>
		spanOf(
			`${run.id}/${step.id}`,
			step,
			axis,
			step.steps && step.steps.length > 0 ? stepSpans(run, step.steps, axis) : undefined,
		),
	);
}

function needsLook(step: RunStep): boolean {
	return isOpen(step.state) || step.state === "failed" || (step.steps ?? []).some(needsLook);
}

/**
 * The rows that open by themselves: every run, and each step that works or failed or holds such a step.
 * The step that holds the checks ends as finished when one check failed, so its own state does not say it.
 */
function opened(run: WorkflowRun, steps: readonly RunStep[]): string[] {
	return steps.flatMap((step) =>
		(step.steps?.length ?? 0) > 0 && needsLook(step)
			? [`${run.id}/${step.id}`, ...opened(run, step.steps ?? [])]
			: [],
	);
}

function toSelection(review: LiveReviewData, value: string | null): Selection | undefined {
	if (value === null) {
		return;
	}
	const run = review.runs.find((item) => value === item.id || value.startsWith(`${item.id}/`));
	if (!run) {
		return;
	}
	if (value === run.id) {
		return { kind: "run", id: run.id };
	}
	const id = value.slice(run.id.length + 1);
	const check = review.checks.find((item) => item.run === run.id && item.step === id);
	return check ? { kind: "check", id: check.id } : { kind: "step", run: run.id, id };
}

function toValue(review: LiveReviewData, selected: Selection | undefined) {
	if (selected?.kind === "run") {
		return selected.id;
	}
	if (selected?.kind === "step") {
		return `${selected.run}/${selected.id}`;
	}
	if (selected?.kind === "check") {
		const check = review.checks.find((item) => item.id === selected.id);
		return check?.step === undefined ? null : `${check.run}/${check.step}`;
	}
	return null;
}

export interface WorkflowRunsProps {
	review: LiveReviewData;
	now: number;
	axis: { start: number; end: number };
	selected?: Selection;
	onSelect: (selection?: Selection) => void;
	/** A link to the workflow in the version that ran, for a reader who may open it. */
	workflowLink?: (run: WorkflowRun, name: ReactNode) => ReactNode;
}

/** Which workflows ran, and their steps on one time axis. */
export function WorkflowRuns({
	review,
	now,
	axis,
	selected,
	onSelect,
	workflowLink,
}: WorkflowRunsProps) {
	const versions = review.runs.some((run) => run.version !== undefined);
	const costs = review.runs.some((run) => run.cost !== undefined);
	const items = review.runs.map((run) =>
		spanOf(
			run.id,
			{ ...run, note: run.version === undefined ? undefined : `Version ${run.version}` },
			axis,
			stepSpans(run, run.steps, axis),
		),
	);
	const hasSteps = review.runs.some((run) => run.steps.length > 0);
	const model = review.runs.some((run) => hasModel(run.steps));
	const failure = firstFailure(review.runs);
	const wait = longestWait(review.runs, now);
	// The name of a step opens it, as its row in the steps does.
	const nameOf = ({ run, step, inside }: StepInRun) => (
		<>
			<Button
				variant="link"
				size="inline"
				onClick={() => onSelect(toSelection(review, `${run.id}/${step.id}`))}
			>
				{step.name}
			</Button>
			{inside !== undefined && ` (${inside.name})`} in {run.name}
		</>
	);
	return (
		<div className="grid min-w-0 gap-4">
			<Table stacked aria-label="Workflow runs">
				<TableHeader>
					<TableRow variant="static">
						<TableHead>Workflow</TableHead>
						{versions && <TableHead>Version</TableHead>}
						<TableHead>Status</TableHead>
						<TableHead numeric>Duration</TableHead>
						{costs && <TableHead numeric>Cost</TableHead>}
					</TableRow>
				</TableHeader>
				<TableBody>
					{review.runs.map((run) => (
						<TableRow key={run.id} variant="static">
							<TableHead scope="row" variant="body">
								<span className="font-medium">{workflowLink?.(run, run.name) ?? run.name}</span>
								{run.continued !== undefined && (
									<span className="block text-xs font-normal text-muted-foreground">
										{run.continued}
									</span>
								)}
							</TableHead>
							{versions && (
								<TableCell label={run.version === undefined ? undefined : "Version"}>
									{run.version !== undefined && formatNumber(run.version)}
								</TableCell>
							)}
							<TableCell label="Status" className="whitespace-normal">
								<StatusBadge def={definitionFor(STEP_STATE_DEFS, run.state)} />
								{run.reason !== undefined && (
									<span className="block pt-1 text-xs text-muted-foreground">{run.reason}</span>
								)}
							</TableCell>
							<TableCell numeric label={run.span && "Duration"}>
								{run.span && exactDurationText(spanSeconds(run.span, now))}
							</TableCell>
							{costs && (
								<TableCell numeric label={run.cost === undefined ? undefined : "Cost"}>
									{run.cost !== undefined && costText(run.cost)}
								</TableCell>
							)}
						</TableRow>
					))}
				</TableBody>
			</Table>
			{hasSteps && (
				<div className="grid min-w-0 gap-2" data-agent-hidden="">
					{(failure !== undefined || wait !== undefined) && (
						<div className="grid gap-1 text-sm wrap-anywhere">
							{failure !== undefined && (
								<p>
									First failure: {nameOf(failure)}, after{" "}
									{exactDurationText((failure.at - axis.start) / 1000)}.
								</p>
							)}
							{wait !== undefined && (
								<p>
									Longest wait: {nameOf(wait)}, {exactDurationText(wait.seconds)}
									{wait.open && " so far"}.
								</p>
							)}
						</div>
					)}
					<Waterfall
						aria-label="Steps"
						spanLabel="Step"
						items={items}
						range={[0, axis.end - axis.start]}
						format={(value) => exactDurationText(value / 1000)}
						defaultExpanded={review.runs.flatMap((run) => [run.id, ...opened(run, run.steps)])}
						value={toValue(review, selected)}
						onValueChange={(value) => onSelect(toSelection(review, value))}
					/>
					{model && (
						<p className="flex flex-wrap gap-x-4 gap-y-1 text-xs text-muted-foreground">
							<span className="inline-flex items-center gap-1.5">
								<span aria-hidden className="h-2 w-4 rounded-xs bg-muted-foreground" />
								Model working
							</span>
							<span className="inline-flex items-center gap-1.5">
								<span aria-hidden className="h-2 w-4 rounded-xs bg-muted-foreground/30" />
								Reading and waiting
							</span>
						</p>
					)}
				</div>
			)}
		</div>
	);
}

function hasModel(steps: readonly RunStep[]): boolean {
	return steps.some((step) => (step.span?.model?.length ?? 0) > 0 || hasModel(step.steps ?? []));
}
