import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { COMMENT, COVERAGE, RUBRIC } from "./fixtures";
import { ReviewCoverage } from "./ReviewCoverage";

const meta = preview.meta({
	component: ReviewCoverage,
	parameters: { layout: "padded" },
	args: { criteria: COVERAGE },
});

export const SampledAndComplete = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Examined 14 of 18 comments, chosen as a sample.")).toBeVisible();
		await expect(
			canvas.getByText("Found 21 comments. The question applies to 18 comments."),
		).toBeVisible();
		await expect(canvas.getByText("Not examined: 4 left out of the sample.")).toBeVisible();
		await expect(canvas.getByText("Examined the one description.")).toBeVisible();
		await expect(
			canvas.getByRole("list", { name: `Answers: ${RUBRIC.question}` }),
		).toHaveTextContent("9 Clear");
	},
});

export const Exploratory = meta.story({
	args: {
		criteria: [
			{
				key: "review-comments",
				question: RUBRIC.question,
				subject: COMMENT,
				method: "EXPLORATORY",
				found: 40,
				eligible: 40,
				examined: 6,
				notExamined: [
					{ reason: "on files that the change did not touch", count: 30 },
					{ reason: "could not be read", count: 4 },
				],
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Examined 6 of 40 comments, where the work pointed. This was no complete read.",
			),
		).toBeVisible();
		await expect(
			canvas.getByText(
				"Not examined: 30 on files that the change did not touch, 4 could not be read.",
			),
		).toBeVisible();
	},
});

export const NothingToExamine = meta.story({
	args: {
		criteria: [
			{
				key: "review-comments",
				question: RUBRIC.question,
				subject: COMMENT,
				method: "EXHAUSTIVE",
				found: 0,
				eligible: 0,
				examined: 0,
				notExamined: [],
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No comment to examine.")).toBeVisible();
	},
});

export const NoQuestionYet = meta.story({
	args: { criteria: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This review asked no question yet.")).toBeVisible();
	},
});

export const LongNamesOnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		criteria: [
			{
				key: "long",
				question:
					"How clear is each review comment on files of the workspace module and of the practice review pipeline about what to change and why?",
				subject: COMMENT,
				method: "SAMPLED",
				found: 1204,
				eligible: 1180,
				examined: 60,
				notExamined: [
					{ reason: "left out of the sample", count: 1100 },
					{ reason: "on generated files such as webapp/src/api/types.gen.ts", count: 20 },
				],
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Examined 60 of 1,180 comments/u)).toBeVisible();
		await expectNoPageOverflow();
	},
});
