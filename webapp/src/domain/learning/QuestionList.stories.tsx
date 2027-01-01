import { expect, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { ExampleChecks, forEveryone, packagingQuestions } from "./competency-examples";
import { QuestionList } from "./QuestionList";

const meta = preview.meta({
	component: QuestionList,
	parameters: { layout: "padded" },
	args: {
		scope: "me",
		questions: packagingQuestions,
		renderChecks: (question) => <ExampleChecks question={question} />,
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
				"Less than half of your newest work met this. Your four newest pieces of work met this more often than the four before.",
			),
		).toBeVisible();
		await expect(
			canvas.getByRole("list", { name: "Checks: Does the pull request keep to one concern?" }),
		).toBeVisible();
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

/** Everyone in the workspace: how many Checks answered each question, and never a status. */
export const Everyone = meta.story({
	args: { scope: "everyone", questions: forEveryone(packagingQuestions) },
	play: async ({ canvas }) => {
		const first = canvas.getByRole("button", {
			name: /Does the pull request keep to one concern/u,
		});
		await expect(within(first).getByText("72 Checks")).toBeVisible();
		await expect(canvas.queryByText("Needs attention")).toBeNull();
		await userEvent.click(first);
		await expect(await canvas.findByRole("list", { name: /^Checks:/u })).toBeVisible();
		await expect(canvas.queryByText(/your newest work/u)).toBeNull();
	},
});

/** A status never shows for everyone, also when the data carries one. */
export const EveryoneNeverShowsAStatus = meta.story({
	args: { scope: "everyone" },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Needs attention")).toBeNull();
		await expect(canvas.queryByText("Met more often")).toBeNull();
		await expect(canvas.getAllByText("8 Checks").length).toBeGreaterThan(0);
	},
});

export const LongQuestionOnAPhone = meta.story({
	args: {
		questions: [
			{
				key: "long",
				question:
					"Does the description of the pull request say which behavior changed for a person who uses the product, why the team wanted that change now, and what a reviewer should try first to see it?",
				checks: 9,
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
