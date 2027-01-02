import { expect, fn } from "storybook/test";

import preview from "#.storybook/preview";
import type { ReviewQuestion } from "@/api/types.gen";

import { AskedQuestions } from "./AskedQuestions";

function question(id: number, text: string, fields: Partial<ReviewQuestion> = {}): ReviewQuestion {
	return {
		id,
		question: text,
		asked: true,
		basedOn: [],
		outcomes: [],
		relevantTo: [],
		work: { met: 41, partlyMet: 6, notMet: 9, notApplicable: 12, inconclusive: 2 },
		...fields,
	};
}

const CLEAR = "Does each review comment say what to change?";

const meta = preview.meta({
	component: AskedQuestions,
	parameters: { layout: "padded" },
	args: {
		state: {
			status: "ready",
			questions: [
				question(1, CLEAR),
				question(2, "Does the change have a test that fails without it?", {
					work: { met: 18, partlyMet: 0, notMet: 21, notApplicable: 0, inconclusive: 0 },
				}),
				question(3, "Does the description name the reason for the change?", { asked: false }),
			],
		},
		renderAnswers: ({ question: asked }) => <p>Answers to: {asked}</p>,
	},
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const first = canvas.getByRole("button", { name: new RegExp(CLEAR, "u") });
		await expect(first).toHaveAccessibleName(/41 met.*6 partly met.*9 not met/u);
		await expect(canvas.getByText("No review asks this any more.")).toBeVisible();
		await userEvent.click(first);
		await expect(await canvas.findByText(`Answers to: ${CLEAR}`)).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", questions: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No Checks in this time")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading questions…");
	},
});

const onRetry = fn();

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("No connection"), pending: false, onRetry },
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load the questions")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /retry|try again/iu }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});
