import { expect, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import {
	ExampleChecks,
	forEveryone,
	oneConcern,
	packagingQuestions,
	storyReader,
} from "./competency-examples";
import { countedQuestion, type OwnQuestion } from "./question-status";
import { QuestionList } from "./QuestionList";

const meta = preview.meta({
	component: QuestionList,
	parameters: { layout: "padded" },
	args: {
		reader: storyReader,
		scope: "me",
		questions: packagingQuestions,
		renderChecks: (key) => <ExampleChecks questionKey={key} />,
	},
	argTypes: { renderChecks: { control: false } },
});

/** The reader's own work: each question has its status, and a change where one is clear. */
export const Mine = meta.story({
	play: async ({ canvas }) => {
		const first = canvas.getByRole("button", {
			name: /Does the pull request keep to one concern/u,
		});
		await expect(within(first).getByText("Needs attention")).toBeVisible();
		await expect(within(first).getByText("Met more often")).toBeVisible();
		// A question without a clear change says nothing about one.
		const second = canvas.getByRole("button", { name: /say what changed and why/u });
		await expect(within(second).queryByText(/Met (?:more|less) often/u)).toBeNull();
	},
});

/** A question unfolds to what its marks mean and to its Checks. The Checks mount only then. */
export const Unfolded = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list", { name: /^Checks:/u })).toBeNull();
		await userEvent.click(
			canvas.getByRole("button", { name: /Does the pull request keep to one concern/u }),
		);
		await expect(
			await canvas.findByText(
				"Your newest work met this less than half of the time. A partly met answer counts as half. Your four newest pieces of work met this more often than the four before.",
			),
		).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Checks: one-concern" })).toBeVisible();
	},
});

/** Two questions stay open side by side, so that the reader can compare them. */
export const TwoUnfoldedByKeyboard = meta.story({
	play: async ({ canvas }) => {
		await userEvent.tab();
		await userEvent.keyboard("{Enter}");
		await userEvent.tab();
		await userEvent.keyboard(" ");
		await expect(await canvas.findAllByRole("list", { name: /^Checks:/u })).toHaveLength(2);
	},
});

/**
 * Everyone in the workspace: how many Checks answered each question. The data of everyone has no
 * field for a status, so neither the line nor the unfolded part can show one.
 */
export const Everyone = meta.story({
	args: { scope: "everyone", questions: forEveryone(packagingQuestions) },
	play: async ({ canvas }) => {
		const first = canvas.getByRole("button", {
			name: /Does the pull request keep to one concern/u,
		});
		await expect(within(first).getByText("72 Checks")).toBeVisible();
		await userEvent.click(first);
		const panel = await canvas.findByRole("region", {
			name: /Does the pull request keep to one concern/u,
		});
		await expect(within(panel).getByRole("list", { name: "Checks: one-concern" })).toBeVisible();
		// Only the Checks: no sentence about a person stands above them.
		await expect(within(panel).queryByRole("paragraph")).toBeNull();
		await expect(canvas.queryByText(/Needs attention|Mixed|Going well|Not enough yet/u)).toBeNull();
		await expect(canvas.queryByText(/Met (?:more|less) often/u)).toBeNull();
	},
});

// A type that names two fields hides the status and the change that the object still carries.
const hidesAStatus: Pick<OwnQuestion, "key" | "question"> = oneConcern;

/**
 * A counted question that carries a status against its type. The list of everyone reads the count
 * and nothing else, so the status stays out of the line and out of the unfolded part.
 */
export const EveryoneIgnoresAStatusInTheData = meta.story({
	args: {
		scope: "everyone",
		questions: [{ ...countedQuestion({ ...oneConcern, checks: 72 }), ...hidesAStatus }],
	},
	play: async ({ canvas, args }) => {
		await expect(args.questions[0]).toHaveProperty("status", "NEEDS_ATTENTION");
		const question = canvas.getByRole("button", { name: /keep to one concern/u });
		await expect(within(question).getByText("72 Checks")).toBeVisible();
		await userEvent.click(question);
		const panel = await canvas.findByRole("region", { name: /keep to one concern/u });
		await expect(within(panel).queryByRole("paragraph")).toBeNull();
		await expect(canvas.queryByText(/Needs attention|Met (?:more|less) often/u)).toBeNull();
	},
});

/** A question that comes twice shows once, so no two rows answer to one name. */
export const AQuestionGivenTwice = meta.story({
	args: { questions: [oneConcern, oneConcern] },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("button", { name: /keep to one concern/u })).toHaveLength(1);
	},
});

/** "Not enough yet" is a status too. Its sentence says why, and nothing about a partly met answer. */
export const NotEnoughYet = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /each commit subject/u }));
		await expect(
			await canvas.findByText(
				"Fewer than four pieces of your work have an answer in the last 90 days.",
			),
		).toBeVisible();
	},
});

export const LongQuestionOnAPhone = meta.story({
	args: {
		questions: [
			{
				key: "long",
				question:
					"Does the description of the pull request say which behavior changed for a person who uses the product, why the team wanted that change now, and what a reviewer should try first to see it?",
				status: "NEEDS_ATTENTION",
				change: "DECLINING",
			},
			...packagingQuestions,
		],
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
