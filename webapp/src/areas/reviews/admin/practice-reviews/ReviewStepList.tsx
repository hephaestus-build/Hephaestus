import { type ReactNode, useState } from "react";

import type { ReviewStep } from "@/api/types.gen";
import {
	REVIEW_STEP_KIND_LABELS,
	REVIEW_STEP_REASON_SENTENCES,
	REVIEW_STEP_STATE_DEFS,
	UNKNOWN_STEP_REASON,
} from "@/areas/reviews/vocabulary/review-step-defs";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { durationBetween } from "@/lib/dates";

import { ReviewDayTime } from "@/areas/reviews/vocabulary/ReviewDayTime";
import { countOf } from "./lineage-chain";
import { type ReviewStepNode, stepTree } from "./review-steps";

/** How many steps of one parent stand open. A loop can have a round for each file. */
export const STEPS_OPEN = 10;

export interface ReviewStepListProps {
	/** Every step, in the order in which they began. */
	steps: readonly ReviewStep[];
	renderDetail?: (step: ReviewStep) => ReactNode;
}

/** The named steps that a review program stored, each inside the step that it ran in. */
export function ReviewStepList({ steps, renderDetail }: ReviewStepListProps) {
	return <Steps label="Steps" nodes={stepTree(steps)} renderDetail={renderDetail} />;
}

function Steps({
	label,
	nodes,
	renderDetail,
}: {
	label: string;
	nodes: readonly ReviewStepNode[];
	renderDetail: ReviewStepListProps["renderDetail"];
}) {
	const [all, setAll] = useState(false);
	const rest = nodes.slice(STEPS_OPEN);
	const failed = rest.filter(({ step }) => step.state === "FAILED").length;
	const more = `Show ${countOf(rest.length, "more step", "more steps")}`;
	return (
		<div className="min-w-0 space-y-3 text-sm">
			<ol aria-label={label} className="space-y-3">
				{(all ? nodes : nodes.slice(0, STEPS_OPEN)).map((node) => (
					<Step key={node.step.id} node={node} renderDetail={renderDetail} />
				))}
			</ol>
			{rest.length > 0 && (
				<Button
					variant="link"
					size="inline"
					className="text-muted-foreground"
					onClick={() => setAll(!all)}
				>
					{all ? "Show fewer steps" : more + (failed > 0 ? `, ${failed} failed` : "")}
				</Button>
			)}
		</div>
	);
}

function Step({
	node: { step, round, children },
	renderDetail,
}: {
	node: ReviewStepNode;
	renderDetail: ReviewStepListProps["renderDetail"];
}) {
	const { name, label, practice, kind, state, reason, startedAt, endedAt } = step;
	return (
		<li className="min-w-0 space-y-1">
			<div className="flex flex-wrap items-center gap-x-2 gap-y-1">
				<span className="min-w-0 font-medium break-words">
					{name}
					{practice !== null && <> · {practice.name}</>}
				</span>
				{round !== undefined && (
					<span className="tabular-nums">
						{kind === "WORKFLOW" ? "Run" : "Round"} {round}
					</span>
				)}
				<StatusBadge def={definitionFor(REVIEW_STEP_STATE_DEFS, state)} />
				{label !== null && <span className="text-muted-foreground">{label}</span>}
				<span className="text-muted-foreground">
					{definitionFor(REVIEW_STEP_KIND_LABELS, kind, "Unknown kind")}
				</span>
				<span className="text-muted-foreground tabular-nums">
					Started <ReviewDayTime at={startedAt} />
				</span>
				{endedAt !== null && (
					<span className="text-muted-foreground tabular-nums">
						Ran for {durationBetween(startedAt, endedAt)}
					</span>
				)}
			</div>
			{reason !== null && (
				<p className="text-muted-foreground">
					{definitionFor(REVIEW_STEP_REASON_SENTENCES, reason, UNKNOWN_STEP_REASON)}
				</p>
			)}
			{step.contents === "STORED" && renderDetail !== undefined && (
				<Collapsible>
					<CollapsibleSummary>Inspect {label ?? name}</CollapsibleSummary>
					<CollapsibleContent>{renderDetail(step)}</CollapsibleContent>
				</Collapsible>
			)}
			{children.length > 0 && (
				<div className="border-l pt-2 pl-4">
					<Steps label={`Steps inside ${name}`} nodes={children} renderDetail={renderDetail} />
				</div>
			)}
		</li>
	);
}
