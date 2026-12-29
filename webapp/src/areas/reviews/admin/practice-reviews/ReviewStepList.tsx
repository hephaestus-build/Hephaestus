import { useId, useState } from "react";
import { flushSync } from "react-dom";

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

import { InlineLink } from "@/components/ui/inline-link";

import { ReviewDayTime } from "@/areas/reviews/vocabulary/ReviewDayTime";
import { countOf } from "./lineage-chain";
import { type ReviewStepNode, firstFailedStep, reviewDuration, stepTree } from "./review-steps";

/** How many steps of one parent stand open. A loop can have a round for each file. */
export const STEPS_OPEN = 10;

export interface ReviewStepListProps {
	/** Every step, in the order in which they began. */
	steps: readonly ReviewStep[];
	onInspect?: (step: ReviewStep) => void;
}

/** The named steps that a review program stored, each inside the step that it ran in. */
export function ReviewStepList({ steps, onInspect }: ReviewStepListProps) {
	const failure = firstFailedStep(steps);
	const target = useId();
	const [expanded, setExpanded] = useState(new Set<string>());
	const tree = stepTree(steps);
	const controls = {
		expanded,
		target,
		failure,
		toggle: (key: string) => {
			const next = new Set(expanded);
			if (next.has(key)) {
				next.delete(key);
			} else {
				next.add(key);
			}
			setExpanded(next);
		},
	};
	function jump() {
		const next = new Set(expanded);
		function reveal(nodes: readonly ReviewStepNode[], parent: string): boolean {
			const index = nodes.findIndex(
				(node) => node.step === failure || reveal(node.children, node.step.id),
			);
			if (index >= STEPS_OPEN) {
				next.add(parent);
			}
			return index !== -1;
		}
		reveal(tree, "");
		// The browser resolves the fragment after the click. Mount the target before it does.
		flushSync(() => setExpanded(next));
	}
	return (
		<div className="space-y-2">
			{failure && (
				<InlineLink href={`#${target}`} target="_self" onClick={jump}>
					First failure
				</InlineLink>
			)}
			<Steps parent="" controls={controls} label="Steps" nodes={tree} onInspect={onInspect} />
		</div>
	);
}

interface StepControls {
	expanded: ReadonlySet<string>;
	target: string;
	failure?: ReviewStep;
	toggle: (parent: string) => void;
}

function Steps({
	parent,
	controls,
	label,
	nodes,
	onInspect,
}: {
	parent: string;
	controls: StepControls;
	label: string;
	nodes: readonly ReviewStepNode[];
	onInspect: ReviewStepListProps["onInspect"];
}) {
	const all = controls.expanded.has(parent);
	const rest = nodes.slice(STEPS_OPEN);
	const failed = rest.filter(({ step }) => step.state === "FAILED").length;
	const more = `Show ${countOf(rest.length, "more step", "more steps")}`;
	return (
		<div className="min-w-0 space-y-3 text-sm">
			<ol aria-label={label} className="space-y-3">
				{(all ? nodes : nodes.slice(0, STEPS_OPEN)).map((node) => (
					<Step controls={controls} key={node.step.id} node={node} onInspect={onInspect} />
				))}
			</ol>
			{rest.length > 0 && (
				<Button
					variant="link"
					size="inline"
					className="text-muted-foreground"
					onClick={() => controls.toggle(parent)}
				>
					{all ? "Show fewer steps" : more + (failed > 0 ? `, ${failed} failed` : "")}
				</Button>
			)}
		</div>
	);
}

function Step({
	controls,
	node: { step, round, children },
	onInspect,
}: {
	controls: StepControls;
	node: ReviewStepNode;
	onInspect: ReviewStepListProps["onInspect"];
}) {
	const { name, label, practice, kind, state, reason, startedAt, endedAt } = step;
	return (
		<li
			id={step === controls.failure ? controls.target : undefined}
			tabIndex={step === controls.failure ? -1 : undefined}
			className="min-w-0 space-y-1 rounded-sm focus:outline-2 focus:outline-ring"
		>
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
						Ran for {reviewDuration(endedAt.getTime() - startedAt.getTime())}
					</span>
				)}
			</div>
			{reason !== null && (
				<p className="text-muted-foreground">
					{definitionFor(REVIEW_STEP_REASON_SENTENCES, reason, UNKNOWN_STEP_REASON)}
				</p>
			)}
			{step.contents === "STORED" && onInspect !== undefined && (
				<Button variant="link" size="inline" onClick={() => onInspect(step)}>
					Inspect {label ?? name}
				</Button>
			)}
			{children.length > 0 && (
				<div className="border-l pt-2 pl-4">
					<Steps
						parent={step.id}
						controls={controls}
						label={`Steps inside ${name}`}
						nodes={children}
						onInspect={onInspect}
					/>
				</div>
			)}
		</li>
	);
}
