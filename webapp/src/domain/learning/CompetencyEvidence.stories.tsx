import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import {
	clearComments,
	competencies,
	competenciesOfEveryone,
	storyReader,
} from "./competency-examples";
import { CompetencyEvidenceList } from "./CompetencyEvidence";
import { storyLink } from "./learning-examples";

const meta = preview.meta({
	component: CompetencyEvidenceList,
	parameters: { layout: "padded" },
	args: {
		reader: storyReader,
		scope: "me",
		competencies,
		entryLink: storyLink,
		state: { status: "ready" },
	},
	argTypes: { state: { control: false }, entryLink: { control: false } },
});

/** The reader's own work: each competency shows how many of its questions have which status. */
export const Mine = meta.story({
	play: async ({ canvas }) => {
		const row = canvas.getByRole("link", { name: /^Packaging work for review/u });
		await expect(row).toHaveAttribute("href", "#packaging-work-for-review");
		await expect(
			within(row)
				.getAllByRole("listitem")
				.map((item) => item.textContent),
		).toStrictEqual(["1Needs attention", "1Mixed", "2Going well", "1Not enough yet"]);
		await expect(
			within(canvas.getByRole("link", { name: /^Inviting different views/u })).getByText(
				"No questions yet",
			),
		).toBeVisible();
	},
});

/**
 * The learning outcomes stand under their competency, each with the questions that say something
 * about it. They are counts of questions: no mark says that the reader reached an outcome.
 */
export const LearningOutcomes = meta.story({
	play: async ({ canvas }) => {
		const outcomes = within(
			canvas.getByRole("list", { name: "Learning outcomes of Packaging work for review" }),
		);
		const outcome = outcomes.getByRole("link", { name: /^I can keep a pull request/u });
		await expect(outcome).toHaveAttribute("href", "#scope-one-concern");
		await expect(
			within(outcome)
				.getAllByRole("listitem")
				.map((item) => item.textContent),
		).toStrictEqual(["1Needs attention", "1Going well"]);
		// An outcome without a question says nothing of its own. The name is all that the link has.
		await expect(
			canvas.getByRole("link", { name: "I can choose the cheapest test" }),
		).toBeVisible();
		await expect(
			canvas.queryByRole("list", { name: "Learning outcomes of Acting on review feedback" }),
		).toBeNull();
	},
});

/** Everyone in the workspace: counts of Checks and questions, and never a status. */
export const Everyone = meta.story({
	args: { scope: "everyone", competencies: competenciesOfEveryone },
	play: async ({ canvas }) => {
		const row = canvas.getByRole("link", { name: /^Packaging work for review/u });
		await expect(within(row).getByText("297 Checks on 5 questions")).toBeVisible();
		// "Acting on review feedback" shares a question with it. Each row counts its own questions.
		await expect(
			within(canvas.getByRole("link", { name: /^Acting on review feedback/u })).getByText(
				"99 Checks on 2 questions",
			),
		).toBeVisible();
		await expect(
			within(canvas.getByRole("link", { name: /^I can keep a pull request/u })).getByText(
				"135 Checks on 2 questions",
			),
		).toBeVisible();
		await expect(canvas.queryByText("Going well")).toBeNull();
		await expect(canvas.queryByRole("list", { name: "Questions by status" })).toBeNull();
	},
});

/** A question that comes twice in one row counts once, in the count and in the ring. */
export const AQuestionGivenTwice = meta.story({
	args: {
		scope: "everyone",
		competencies: competenciesOfEveryone.map((competency) => ({
			...competency,
			questions: [...competency.questions, ...competency.questions],
		})),
	},
	play: async ({ canvas }) => {
		const row = canvas.getByRole("link", { name: /^Packaging work for review/u });
		await expect(within(row).getByText("297 Checks on 5 questions")).toBeVisible();
	},
});

/** Questions that name no competency keep a row at the end, so that no Check is missing. */
export const WithOtherQuestions = meta.story({
	args: { other: { questions: [clearComments], link: storyLink("other-questions") } },
	play: async ({ canvas }) => {
		const rows = canvas.getAllByRole("link");
		await expect(rows.at(-1)).toHaveAccessibleName(/^Other questions/u);
	},
});

export const Empty = meta.story({
	args: { competencies: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No competencies yet")).toBeVisible();
		await expect(canvas.getByText(/After reviews of your work/u)).toBeVisible();
	},
});

export const EmptyForEveryone = meta.story({
	args: { scope: "everyone", competencies: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/After reviews in this workspace/u)).toBeVisible();
	},
});

export const OnAPhone = meta.story({
	args: { other: { questions: [clearComments], link: storyLink("other-questions") } },
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		// The counts stand below the text and start where the name starts.
		const row = canvas.getByRole("link", { name: /^Packaging work for review/u });
		const name = within(row).getByText("Packaging work for review");
		const counts = within(row).getByRole("list", { name: "Questions by status" });
		await expect(counts.getBoundingClientRect().top).toBeGreaterThan(
			name.getBoundingClientRect().bottom,
		);
		await expect(counts.getBoundingClientRect().left).toBeCloseTo(
			name.getBoundingClientRect().left,
			0,
		);
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
