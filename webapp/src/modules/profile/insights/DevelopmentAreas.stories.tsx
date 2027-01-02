import { expect, fn, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	clearComments,
	competencies,
	storyReader,
	withoutQuestions,
} from "@/domain/learning/competency-examples";
import { storyLink } from "@/domain/learning/learning-examples";
import { Stateful } from "@/stories/stateful";

import { DevelopmentAreas } from "./DevelopmentAreas";

const meta = preview.meta({
	component: DevelopmentAreas,
	parameters: { layout: "padded" },
	args: {
		reader: storyReader,
		competencies,
		entryLink: storyLink,
		state: { status: "ready" },
	},
	argTypes: { state: { control: false }, entryLink: { control: false } },
});

/**
 * The ring counts each question once, also a question that two competencies share, or that a
 * competency shares with its learning outcome.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 2, name: "Development areas" }),
		).toBeVisible();
		await expect(canvas.getByText("8 questions")).toBeVisible();
		const [summary] = canvas.getAllByRole("list", { name: "Questions by status" });
		await expect(
			within(summary ?? document.body)
				.getAllByRole("listitem")
				.map((item) => item.textContent),
		).toStrictEqual(["1Needs attention", "2Mixed", "3Going well", "2Not enough yet"]);
		await expect(
			within(canvas.getByRole("list", { name: "Competencies" })).getAllByRole("link"),
			// Four competencies and their five learning outcomes.
		).toHaveLength(9);
	},
});

export const WithOtherQuestions = meta.story({
	args: { other: { questions: [clearComments], link: storyLink("other-questions") } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("9 questions")).toBeVisible();
	},
});

/**
 * Competencies exist, and none has a question to show. The section does not say why: a review can
 * have run and left no answer that the reader can see. No ring of nothing.
 */
export const NoQuestionsToShow = meta.story({
	args: {
		competencies: withoutQuestions,
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/^No questions to show\. A question appears under its competency/u),
		).toBeVisible();
		await expect(canvas.queryByText("0 questions")).toBeNull();
		await expect(canvas.getAllByText("No questions yet")).toHaveLength(4);
	},
});

export const NoCompetencies = meta.story({
	args: { competencies: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No competencies yet")).toBeVisible();
		await expect(canvas.queryByText(/No questions to show/u)).toBeNull();
	},
});

export const Loading = meta.story({
	args: { competencies: [], state: { status: "loading" } },
	play: async ({ canvas }) => {
		await waitFor(async () =>
			expect(canvas.getByRole("status")).toHaveTextContent("Loading competencies"),
		);
	},
});

/** After Retry loads the list, focus goes to the heading of the section. */
export const FocusAfterRetry = meta.story({
	render: (args) => (
		<Stateful initial={false}>
			{(loaded, setLoaded) => (
				<DevelopmentAreas
					{...args}
					state={
						loaded
							? { status: "ready" }
							: { status: "error", pending: false, error: null, onRetry: () => setLoaded(true) }
					}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the competencies")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Development areas" })).toHaveFocus(),
		);
	},
});

export const LoadFailed = meta.story({
	args: {
		competencies: [],
		state: { status: "error", pending: false, error: null, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the competencies")).toBeVisible();
		await expect(canvas.queryByText(/questions$/u)).toBeNull();
	},
});
