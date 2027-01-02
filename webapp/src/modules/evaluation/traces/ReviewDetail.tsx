import { XIcon } from "lucide-react";
import type { ReactNode } from "react";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { LazyEvidenceExcerpt } from "@/domain/evidence/evidence-scope";
import { exactDurationText } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import { formatNumber } from "@/lib/numbers";
import {
	findStep,
	modelSeconds,
	spanSeconds,
	type LiveReviewData,
	type Problem,
	type RunStep,
	type Selection,
	type Span,
	type WorkflowRun,
} from "@/modules/reviews/runs/shared/live-review";
import {
	checkDef,
	costText,
	StateIcon,
	STEP_KIND_DEFS,
	STEP_STATE_DEFS,
} from "@/modules/reviews/runs/shared/live-review-defs";

function Timing({ span, now }: { span: Span; now: number }) {
	const total = spanSeconds(span, now);
	const model = modelSeconds(span);
	return (
		<>
			<DescriptionListRow label={span.end === undefined ? "Running for" : "Duration"}>
				{exactDurationText(total)}
			</DescriptionListRow>
			{model > 0 && (
				<DescriptionListRow label="Model working">{exactDurationText(model)}</DescriptionListRow>
			)}
			{model > 0 && (
				<DescriptionListRow label="Reading and waiting">
					{exactDurationText(Math.max(0, total - model))}
				</DescriptionListRow>
			)}
		</>
	);
}

function ProblemBlock({ problem }: { problem: Problem }) {
	return (
		<article className="grid min-w-0 gap-2">
			<p className="font-medium">{problem.summary}</p>
			{problem.evidence ? (
				<LazyEvidenceExcerpt state={{ status: "ready", piece: problem.evidence }} />
			) : (
				problem.place !== undefined && (
					<p className="text-sm text-muted-foreground">
						<bdi>{problem.place}</bdi>
					</p>
				)
			)}
			{problem.nextStep !== undefined && <p className="text-sm">{problem.nextStep}</p>}
			{problem.history !== undefined && (
				<p className="text-xs text-muted-foreground">{problem.history}</p>
			)}
		</article>
	);
}

function StepRows({
	run,
	steps,
	onSelect,
}: {
	run: WorkflowRun;
	steps: readonly RunStep[];
	onSelect: (selection: Selection) => void;
}) {
	return (
		<ul className="grid min-w-0 divide-y rounded-lg border text-sm">
			{steps.map((step) => {
				const kind = definitionFor(STEP_KIND_DEFS, step.kind, STEP_KIND_DEFS.step);
				const Kind = kind.icon;
				return (
					<li key={step.id} className="flex min-w-0 items-center gap-2 px-3 py-2">
						<StateIcon state={step.state} />
						<Button
							variant="ghost"
							size="inline"
							className="min-w-0 shrink justify-start text-start"
							onClick={() => onSelect({ kind: "step", run: run.id, id: step.id })}
						>
							{step.name}
						</Button>
						{step.note !== undefined && (
							<span className="text-xs text-muted-foreground">{step.note}</span>
						)}
						<span className="ms-auto inline-flex shrink-0 items-center gap-1 text-xs text-muted-foreground">
							<Kind aria-hidden className="size-3.5" />
							{kind.label}
						</span>
					</li>
				);
			})}
		</ul>
	);
}

function Heading({
	kind,
	title,
	badge,
	onClose,
}: {
	kind: string;
	title: ReactNode;
	badge?: ReactNode;
	onClose: () => void;
}) {
	return (
		<header className="flex min-w-0 items-start justify-between gap-3">
			<div className="grid min-w-0 gap-1">
				<p className="text-xs text-muted-foreground">{kind}</p>
				<h2 className="min-w-0 text-base font-semibold wrap-anywhere">{title}</h2>
				{badge}
			</div>
			<Button variant="ghost" size="icon-sm" aria-label="Close details" onClick={onClose}>
				<XIcon aria-hidden />
			</Button>
		</header>
	);
}

export interface ReviewDetailProps {
	review: LiveReviewData;
	selected: Selection;
	onSelect: (selection?: Selection) => void;
	/** The stored record of the open step or check: reads, answers and instructions. */
	record?: ReactNode;
	/** Actions on the open run, such as running its workflow again. */
	runActions?: (run: WorkflowRun) => ReactNode;
}

interface OpenProps extends Pick<ReviewDetailProps, "review" | "onSelect" | "runActions"> {
	id: string;
	now: number;
	close: () => void;
}

function RunDetail({ review, id, now, onSelect, runActions, close }: OpenProps) {
	const run = review.runs.find((item) => item.id === id);
	if (!run) {
		return null;
	}
	return (
		<div className="grid min-w-0 gap-4">
			<Heading
				kind="Workflow run"
				title={run.name}
				badge={
					<div className="flex flex-wrap items-center gap-2">
						<StatusBadge def={definitionFor(STEP_STATE_DEFS, run.state)} />
						{runActions?.(run)}
					</div>
				}
				onClose={close}
			/>
			{run.reason !== undefined && <p className="text-sm">{run.reason}</p>}
			<DescriptionList variant="compact" size="sm">
				{run.version !== undefined && (
					<DescriptionListRow label="Version">{formatNumber(run.version)}</DescriptionListRow>
				)}
				{run.span && <Timing span={run.span} now={now} />}
				{run.cost !== undefined && (
					<DescriptionListRow label="Cost">{costText(run.cost)}</DescriptionListRow>
				)}
				{run.tokens !== undefined && run.tokens > 0 && (
					<DescriptionListRow label="Tokens">{formatNumber(run.tokens)}</DescriptionListRow>
				)}
			</DescriptionList>
			{run.continued !== undefined && <p className="text-sm">{run.continued}</p>}
			{run.steps.length > 0 && <StepRows run={run} steps={run.steps} onSelect={onSelect} />}
		</div>
	);
}

/** One workflow run, one check or one step, with its evidence. */
export function ReviewDetail({
	review,
	selected,
	onSelect,
	record,
	runActions,
}: ReviewDetailProps) {
	const now = useNow();
	const close = () => onSelect();
	if (selected.kind === "run") {
		return (
			<RunDetail
				review={review}
				id={selected.id}
				now={now}
				onSelect={onSelect}
				runActions={runActions}
				close={close}
			/>
		);
	}
	const check =
		selected.kind === "check" ? review.checks.find((item) => item.id === selected.id) : undefined;
	const run = review.runs.find(
		(item) => item.id === (selected.kind === "step" ? selected.run : check?.run),
	);
	const stepId = selected.kind === "step" ? selected.id : check?.step;
	const step = run && stepId !== undefined ? findStep(run.steps, stepId) : undefined;
	if (!run || (!check && !step)) {
		return null;
	}
	return (
		<div className="grid min-w-0 gap-4">
			<Heading
				kind={check ? `Practice · ${run.name}` : `Step · ${run.name}`}
				title={check?.practiceName ?? step?.name}
				badge={
					<div>
						<StatusBadge
							def={
								check ? checkDef(check) : definitionFor(STEP_STATE_DEFS, step?.state ?? "queued")
							}
						/>
					</div>
				}
				onClose={close}
			/>
			{check?.summary !== undefined && <p className="text-sm">{check.summary}</p>}
			{(check?.reason ?? step?.reason) !== undefined && (
				<p className="text-sm">{check?.reason ?? step?.reason}</p>
			)}
			{check?.problems.map((problem) => (
				<ProblemBlock key={problem.id} problem={problem} />
			))}
			{step && (
				<DescriptionList variant="compact" size="sm">
					<DescriptionListRow label="Step">
						{step.name} · {definitionFor(STEP_KIND_DEFS, step.kind, STEP_KIND_DEFS.step).label}
					</DescriptionListRow>
					{step.note !== undefined && (
						<DescriptionListRow label="Progress">{step.note}</DescriptionListRow>
					)}
					{step.span && <Timing span={step.span} now={now} />}
				</DescriptionList>
			)}
			{step?.steps && step.steps.length > 0 && (
				<StepRows run={run} steps={step.steps} onSelect={onSelect} />
			)}
			{record}
		</div>
	);
}
