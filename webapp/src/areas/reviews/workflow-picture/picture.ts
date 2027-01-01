import type { WorkflowNode } from "@/areas/reviews/admin/workflows/workflow-graph";
import { formatNumber } from "@/lib/numbers";

import type { StepState } from "@/areas/reviews/live-review/live-review";

export type SubjectKind =
	| "PULL_REQUEST"
	| "REVIEW"
	| "COMMENT"
	| "COMMIT"
	| "FILE"
	| "ISSUE"
	| "MESSAGE"
	| "DOCUMENT"
	| "DESIGN";
/** How an answer reads in a practice profile. An option without it has no reading. */
export type Reading = "STRENGTH" | "NEEDS_WORK";
export type Evaluator = "MODEL" | "RULE" | "TOOL" | "PERSON";
export type ExpectedOf = "MAKER" | "ITEM_AUTHOR" | "CLOSER";
export type AnswerForm = "DECISION" | "RUBRIC" | "CATEGORY" | "MEASUREMENT";

export interface CriterionOption {
	key: string;
	label: string;
	/** What one can observe when this option is right. */
	anchor: string;
	readsAs?: Reading;
}
export type Basis =
	| { kind: "PRACTICE"; name: string; text: string }
	| { kind: "PASSAGE"; text: string; source: string }
	/** A requirement of the work itself, such as an acceptance criterion of its issue. */
	| { kind: "WORK" };
/** One version of a criterion: what a Check asks, about what, of whom, and how it can be answered. */
export type Criterion = {
	key: string;
	question: string;
	/** Absent: it applies to every subject of its kind. */
	appliesWhen?: string;
	subject: SubjectKind;
	expectedOf: ExpectedOf;
	basis: Basis;
} & (
	| { form: Exclude<AnswerForm, "MEASUREMENT">; options: readonly CriterionOption[] }
	| { form: "MEASUREMENT"; unit: string; method: string }
);

/** One Workflow version as it can be drawn without a run. The caller words `when` and the reads. */
export interface PictureWorkflow {
	key: string;
	name: string;
	version?: number;
	/** What starts a Review with this Workflow, one sentence each. */
	when: readonly string[];
	reads: readonly { key: string; name: string; required: boolean }[];
	criteria: readonly Criterion[];
	steps: readonly WorkflowNode[];
}

export interface Measured {
	value: number;
	of?: number;
}
/** What one Review knows about one criterion: how much it examined and what it answered. */
export type CriterionFacts =
	| { state: "queued" }
	/** The Workflow took another branch. */
	| { state: "skipped"; decision: string }
	| { state: "failed"; failure: string }
	| {
			state: "running" | "finished";
			/** Absent when the list of subjects could not be read to its end. */
			found?: number;
			eligible: number;
			examined: number;
			notChecked: readonly { count: number; reason: string }[];
			/** Examined subjects that got no answer, with what was missing. */
			inconclusive: readonly { count: number; missing: string }[];
			/** By option key. A measurement has `measured` instead. */
			answers?: Readonly<Record<string, number>>;
			measured?: readonly Measured[];
	  };
export interface ReadFacts {
	state: Extract<StepState, "queued" | "running" | "finished" | "failed">;
	found?: number;
	read?: number;
	notRead: readonly { count?: number; reason: string }[];
}
export interface PictureFinding {
	id: string;
	kind: "STRENGTH" | "PROBLEM";
	statement: string;
	/** How many answers of this Review it explains. Zero: the run reported it by itself. */
	explains: number;
}
/** The facts that one Review adds to the picture of its Workflows. */
export interface ReviewFacts {
	/** What started it, in one sentence. */
	started?: string;
	/** By the key of the read. */
	reads: Readonly<Record<string, ReadFacts>>;
	/** By the key of the criterion. */
	criteria: Readonly<Record<string, CriterionFacts>>;
	/** Absent while no run has reported yet. */
	findings?: readonly PictureFinding[];
}

const SUBJECT_WORDS: Record<SubjectKind, readonly [one: string, many: string]> = {
	PULL_REQUEST: ["pull request", "pull requests"],
	REVIEW: ["review", "reviews"],
	COMMENT: ["comment", "comments"],
	COMMIT: ["commit", "commits"],
	FILE: ["changed file", "changed files"],
	ISSUE: ["issue", "issues"],
	MESSAGE: ["message", "messages"],
	DOCUMENT: ["document", "documents"],
	DESIGN: ["design", "designs"],
};
export function subjectWord(kind: SubjectKind, count: number) {
	return SUBJECT_WORDS[kind][count === 1 ? 0 : 1];
}
/** "20 comments". */
export function subjectCount(kind: SubjectKind, count: number) {
	return `${formatNumber(count)} ${subjectWord(kind, count)}`;
}

const EXPECTED_OF: Record<ExpectedOf, (kind: SubjectKind) => string> = {
	MAKER: (kind) => `The person who made the ${subjectWord(kind, 1)}`,
	ITEM_AUTHOR: () => "The author of the work",
	CLOSER: () => "The person who merged or closed the work",
};
export function expectedOfText(criterion: Pick<Criterion, "expectedOf" | "subject">) {
	return EXPECTED_OF[criterion.expectedOf](criterion.subject);
}

/** "1 of 12 threads", "310 lines". */
export function measuredText({ value, of }: Measured, unit: string) {
	return of === undefined
		? `${formatNumber(value)} ${unit}`
		: `${formatNumber(value)} of ${formatNumber(of)} ${unit}`;
}

/** The criteria of a check step, in the order of the step. A key that the version does not declare is left out. */
export function criteriaOf(workflow: PictureWorkflow, step: WorkflowNode) {
	return (step.criteria ?? []).flatMap((key) => {
		const criterion = workflow.criteria.find((item) => item.key === key);
		return criterion ? [criterion] : [];
	});
}

/** The steps that lead to a check: each check, and each branch, loop or group that holds one. */
export function checkSteps(nodes: readonly WorkflowNode[]): WorkflowNode[] {
	return nodes.flatMap((node) => {
		if (node.kind === "check") {
			return [node];
		}
		const body = checkSteps(node.body);
		const otherwise = checkSteps(node.otherwise ?? []);
		if (body.length === 0 && otherwise.length === 0) {
			return [];
		}
		// A group that is neither a choice nor a repetition adds no fact to the picture.
		if (node.kind !== "branch" && node.kind !== "loop") {
			return [...body, ...otherwise];
		}
		return [{ ...node, body, otherwise: otherwise.length > 0 ? otherwise : undefined }];
	});
}
