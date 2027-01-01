import type { EvidenceCitation } from "@/api/types.gen";
import { reviewItem } from "@/areas/reviews/practice-trace/fixtures";
import { CheckEvidence } from "@/areas/reviews/vocabulary/CheckEvidence";
import { ReviewDayTime } from "@/areas/reviews/vocabulary/ReviewDayTime";
import { ItemReference } from "@/integrations/items/ItemReference";
import { daysBefore } from "@/stories/story-clock";

import type { AnswerOption, CheckResult, CountNoun } from "./check-answer";
import type { CriterionCoverage } from "./ReviewCoverage";

export const DECISION = {
	question: "Does the description link the issue that the change closes?",
	options: [
		{ key: "met", label: "Met", anchor: "The description names the issue.", readsAs: "STRENGTH" },
		{
			key: "not-met",
			label: "Not met",
			anchor: "No issue is named, or the link leads elsewhere.",
			readsAs: "NEEDS_WORK",
		},
	],
} as const satisfies Criterion;

export const RUBRIC = {
	question: "How clear is each review comment about what to change and why?",
	options: [
		{
			key: "clear",
			label: "Clear",
			anchor: "The comment names the change and gives the reason.",
			readsAs: "STRENGTH",
		},
		{
			key: "partly-clear",
			label: "Partly clear",
			anchor: "The comment names the change, and the reader must infer the reason.",
		},
		{
			key: "unclear",
			label: "Unclear",
			anchor: "The reader cannot tell what to change.",
			readsAs: "NEEDS_WORK",
		},
	],
} as const satisfies Criterion;

export const CATEGORY = {
	question: "How did the author test the change?",
	options: [
		{ key: "automated", label: "Automated test", anchor: "A test in the change covers it." },
		{
			key: "manual",
			label: "Manual check",
			anchor: "The description says what was tried by hand.",
		},
		{ key: "none", label: "No test named", anchor: "Neither a test nor a manual check is named." },
	],
} as const satisfies Criterion;

export const MEASUREMENT = {
	question: "How many review threads had no answer when the change merged?",
	unit: { one: "review thread", many: "review threads" },
	method: "Counted on the pull request at the time of the merge.",
} as const;

interface Criterion {
	question: string;
	options: readonly AnswerOption[];
}

export const COMMENT: CountNoun = { one: "comment", many: "comments" };
export const PULL_REQUEST: CountNoun = { one: "pull request", many: "pull requests" };

export function answered(
	form: "decision" | "rubric" | "category",
	option: AnswerOption,
): CheckResult {
	return { status: "ANSWERED", answer: { form, option } };
}

export const MEASURED: CheckResult = {
	status: "ANSWERED",
	answer: { form: "measurement", value: 1, of: 12, unit: MEASUREMENT.unit },
};

export const subject = <ItemReference to={reviewItem.reference} level="placed" />;
export const time = <ReviewDayTime at={daysBefore(2)} />;

function cited(fields: Partial<EvidenceCitation> & Pick<EvidenceCitation, "sourceKind">) {
	return {
		sourcePath: null,
		hidden: null,
		path: null,
		side: null,
		commit: null,
		startLine: null,
		endLine: null,
		quote: null,
		piece: null,
		verification: null,
		...fields,
	} satisfies EvidenceCitation;
}

export const commentEvidence = (
	<CheckEvidence
		headingLevel={5}
		citations={[
			cited({
				sourceKind: "scm.review-threads",
				path: "Thread on MemberLookup.java",
				startLine: 41,
				endLine: 41,
				quote:
					"Please cache this per request, not per workspace: two requests for one workspace can see different members after a role change.",
			}),
		]}
	/>
);

export const descriptionEvidence = (
	<CheckEvidence
		headingLevel={5}
		citations={[
			cited({
				sourceKind: "scm.pull-request.core",
				path: "Pull request description",
				startLine: 3,
				endLine: 3,
				quote: "Speeds up the review path. No issue yet.",
			}),
		]}
	/>
);

export const COVERAGE = [
	{
		key: "review-comments",
		question: RUBRIC.question,
		answers: [
			{ ...RUBRIC.options[0], count: 9 },
			{ ...RUBRIC.options[1], count: 3 },
			{ ...RUBRIC.options[2], count: 2 },
		],
		subject: COMMENT,
		method: "SAMPLED",
		found: 21,
		eligible: 18,
		examined: 14,
		notExamined: [{ reason: "left out of the sample", count: 4 }],
	},
	{
		key: "linked-issue",
		question: DECISION.question,
		subject: { one: "description", many: "descriptions" },
		method: "EXHAUSTIVE",
		found: 1,
		eligible: 1,
		examined: 1,
		notExamined: [],
	},
] satisfies CriterionCoverage[];
