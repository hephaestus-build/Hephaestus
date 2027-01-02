import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import type {
	ComparedAnswer,
	QuestionComparison,
	ReviewAnswers,
	WorkflowComparison,
} from "@/api/types.gen";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";

import { ReviewComparison } from "./ReviewComparison";

const CLEAR: ComparedAnswer = {
	status: "ANSWERED",
	optionKey: "clear",
	label: "Clear",
	interpretation: "MET",
};
const UNCLEAR: ComparedAnswer = {
	status: "ANSWERED",
	optionKey: "unclear",
	label: "Unclear",
	interpretation: "NOT_MET",
};

const question = (fields: Partial<QuestionComparison> = {}): QuestionComparison => ({
	key: "comment-clarity",
	question: "Does the comment say what to change and why?",
	askedBefore: true,
	askedNow: true,
	questionChanged: false,
	unchanged: 3,
	newAnswers: 0,
	changedAnswers: 0,
	notChecked: 0,
	omitted: 0,
	changes: [],
	...fields,
});

const workflow = (fields: Partial<WorkflowComparison> = {}): WorkflowComparison => ({
	key: "review-comments",
	previous: { reviewId: "00000000-0000-4000-8000-000000000001", completedAt: daysBefore(3) },
	questions: [question()],
	findings: [],
	...fields,
});

/** The answers of this review. They give the words of the comment that the comparison names. */
const answers: ReviewAnswers = {
	criteria: [
		{
			key: "comment-clarity",
			question: "Does the comment say what to change and why?",
			subjectType: "comment",
			form: "RUBRIC",
			options: [
				{ key: "clear", label: "Clear", description: "Both are there.", interpretation: "MET" },
			],
			complete: true,
			checks: [
				{
					id: "00000000-0000-4000-8000-000000000011",
					partType: "comment",
					partKey: "1",
					status: "ANSWERED",
					optionKey: "clear",
					fromPerson: false,
					recordedAt: daysBefore(1),
					people: [],
					evidence: [
						{
							kind: "LOCATION",
							ofReviewedWork: true,
							partType: "comment",
							partKey: "1",
							quoteErased: false,
							open: true,
							quote: "Move this check before the save, so that a full team is refused first.",
						},
					],
					disputes: [],
				},
			],
			notChecked: [],
		},
	],
	findings: [],
};

const meta = preview.meta({
	component: ReviewComparison,
	parameters: { layout: "padded" },
	args: { answers, comparison: { workflows: [workflow()] } },
});

/** One line counts the changes. It opens to both answers about each part of the work. */
export const Changed = meta.story({
	args: {
		comparison: {
			workflows: [
				workflow({
					findings: [
						{
							id: "f1",
							kind: "NEGATIVE",
							severity: "MAJOR",
							statement: "The new import has no test for an empty file.",
							partType: "changed_file",
							partKey: "src/import/members.ts",
							change: "STILL_THERE",
						},
						{
							id: "f2",
							kind: "NEGATIVE",
							severity: "MINOR",
							statement: "Two comments ask for a change and do not say why.",
							change: "RESOLVED",
						},
						{
							id: "f3",
							kind: "POSITIVE",
							statement: "The description names how the change was tested.",
							partType: "text",
							change: "NEW",
						},
						{
							id: "f4",
							kind: "NEGATIVE",
							statement: "The title does not name the area.",
							change: "WITHDRAWN",
						},
						{
							id: "f5",
							kind: "NEGATIVE",
							statement: "The migration has no way back.",
							change: "NOT_CHECKED",
						},
					],
					questions: [
						question({
							changedAnswers: 1,
							newAnswers: 2,
							notChecked: 1,
							omitted: 1,
							changes: [
								{
									change: "ANSWER_CHANGED",
									checkId: "00000000-0000-4000-8000-000000000011",
									partType: "comment",
									partKey: "1",
									before: UNCLEAR,
									after: CLEAR,
								},
								{
									change: "NEW",
									checkId: "00000000-0000-4000-8000-000000000012",
									partType: "comment",
									partKey: "2",
									after: { status: "INCONCLUSIVE" },
								},
								{
									change: "NOT_CHECKED",
									partType: "comment",
									partKey: "3",
									before: CLEAR,
									endReason: "SUBJECT_CHANGED",
								},
							],
						}),
						question({
							key: "open-threads",
							question: "How many review threads are still open?",
							unchanged: 0,
							questionChanged: true,
							changedAnswers: 1,
							changes: [
								{
									change: "ANSWER_CHANGED",
									checkId: "00000000-0000-4000-8000-000000000013",
									before: { status: "ANSWERED", value: 4, total: 12 },
									after: { status: "ANSWERED", value: 1, total: 12 },
								},
							],
						}),
					],
				}),
			],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", {
				name: /1 new Finding · 1 Finding resolved · 1 Finding withdrawn · 2 answers changed · 2 new answers · 1 answer not checked again$/u,
			}),
		);
		const findings = canvas.getAllByRole("listitem").map(({ textContent }) => textContent);
		await expect(findings[0]).toContain("The description names how the change was tested.");
		// The words of the comment come from the answers of this review.
		await expect(canvas.getByText(/^Comment “Move this check before the save/u)).toBeVisible();
		await expect(canvas.getByText("4 of 12")).toBeVisible();
		await expect(canvas.getByText("1 of 12")).toBeVisible();
		await expect(canvas.getByText("3 answers stayed the same.")).toBeVisible();
	},
});

/** On a phone, each pair of answers wraps and nothing leaves the page. */
export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: Changed.input.args,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Since the review of/u }));
		await expect(canvas.getByText("4 of 12")).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** A plain sentence, with nothing to open. */
export const NothingChanged = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Nothing changed since the review of/u)).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** A Finding that is still open is no change, and the reader can still see which one it is. */
export const OnlyStillOpen = meta.story({
	args: {
		comparison: {
			workflows: [
				workflow({
					findings: [
						{
							id: "f1",
							kind: "NEGATIVE",
							severity: "MAJOR",
							statement: "The new import has no test for an empty file.",
							change: "STILL_THERE",
						},
					],
				}),
			],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /: no changes$/u }));
		await expect(canvas.getByText("Still open")).toBeVisible();
	},
});

/** The workflow asks other questions than before, so the two reviews do not compare one to one. */
export const OtherQuestions = meta.story({
	args: {
		comparison: {
			workflows: [
				workflow({
					questions: [
						question({
							askedBefore: false,
							unchanged: 0,
							newAnswers: 1,
							changes: [
								{
									change: "NEW",
									checkId: "00000000-0000-4000-8000-000000000011",
									partType: "comment",
									partKey: "1",
									after: CLEAR,
								},
							],
						}),
						question({
							key: "comment-tone",
							question: "Is the comment about the work and not about the person?",
							askedNow: false,
							unchanged: 0,
							notChecked: 1,
							changes: [
								{
									change: "NOT_CHECKED",
									partType: "comment",
									partKey: "1",
									before: CLEAR,
									endReason: "NO_LONGER_ASKED",
								},
							],
						}),
					],
				}),
			],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Since the review of/u }));
		await expect(canvas.getByText("The review before did not ask this question.")).toBeVisible();
		await expect(canvas.getByText("This review no longer asks this question.")).toBeVisible();
		await expect(canvas.getByText("No answer stayed the same.")).toBeVisible();
	},
});

/** The first workflow ran before on another day than the second, and the third never did. */
export const TwoReviewsBefore = meta.story({
	args: {
		comparison: {
			workflows: [
				workflow(),
				workflow({
					key: "description",
					previous: {
						reviewId: "00000000-0000-4000-8000-000000000002",
						completedAt: daysBefore(9),
					},
				}),
				workflow({ key: "tests", previous: undefined, questions: [] }),
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText(/^Nothing changed since the review of/u)).toHaveLength(2);
	},
});

/** No review of this work came before, so there is nothing to say. */
export const FirstReview = meta.story({
	args: { comparison: { workflows: [workflow({ previous: undefined, questions: [] })] } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/since the review of/iu)).toBeNull();
	},
});
