import { expect, fn, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { CompetencyList } from "./CompetencyList";
import { exampleCompetencies, storyLink } from "./learning-examples";

const other = {
	name: "Everything else",
	summary: "What belongs to no competency.",
	link: storyLink("other"),
};

const meta = preview.meta({
	component: CompetencyList,
	parameters: { layout: "padded" },
	args: {
		competencies: exampleCompetencies,
		entryLink: storyLink,
		emptyText: "A workspace admin adds competencies on Learning.",
		state: { status: "ready" },
	},
	argTypes: { state: { control: false }, entryLink: { control: false } },
});

/** Each competency with its learning outcomes under it. Nothing says that somebody reached one. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Packaging work for review/u })).toHaveAttribute(
			"href",
			"#packaging-work-for-review",
		);
		await expect(
			within(
				canvas.getByRole("list", { name: "Learning outcomes of Packaging work for review" }),
			).getByRole("link", { name: "I can keep a pull request to one concern" }),
		).toHaveAttribute("href", "#scope-one-concern");
		await expect(
			canvas.queryByRole("list", { name: "Learning outcomes of Acting on review feedback" }),
		).toBeNull();
	},
});

/** A caller can give each row something for its end, and one row after the competencies. */
export const WithEvidence = meta.story({
	args: {
		competencies: exampleCompetencies.map((competency) => ({
			...competency,
			evidence: <span className="text-xs text-muted-foreground">Two notes</span>,
		})),
		other,
	},
	play: async ({ canvas }) => {
		await expect(
			within(canvas.getByRole("link", { name: /^Testing your changes/u })).getByText("Two notes"),
		).toBeVisible();
		await expect(canvas.getAllByRole("link").at(-1)).toHaveAccessibleName(/^Everything else/u);
	},
});

/** The level of a learning outcome is open over the page. Its row has the bar, and not its competency. */
export const OpenOutcome = meta.story({
	args: { open: { competency: "packaging-work-for-review", outcome: "explain-the-change" } },
	play: async ({ canvas }) => {
		const current = canvas
			.getAllByRole("listitem")
			.filter((item) => item.getAttribute("aria-current") === "true");
		await expect(current).toHaveLength(1);
		await expect(
			within(current[0] ?? document.body).getByRole("link", { name: /^I can explain/u }),
		).toBeVisible();
	},
});

/** The row whose level is open over the page keeps a bar. */
export const OpenRow = meta.story({
	args: { open: { competency: "testing-your-changes" } },
	play: async ({ canvas }) => {
		const current = canvas
			.getAllByRole("listitem")
			.filter((item) => item.getAttribute("aria-current") === "true");
		await expect(current).toHaveLength(1);
		await expect(
			within(current[0] ?? document.body).getByRole("link", { name: /^Testing your changes/u }),
		).toBeVisible();
	},
});

/** A competency can have any key. Its row and the row after the competencies are never both marked. */
export const ACompetencyWithTheKeyOfTheOtherRow = meta.story({
	args: {
		competencies: exampleCompetencies.map((competency, index) =>
			index === 0 ? { ...competency, key: "other" } : competency,
		),
		other,
		open: { competency: "other" },
	},
	play: async ({ canvas }) => {
		const current = canvas
			.getAllByRole("listitem")
			.filter((item) => item.getAttribute("aria-current") === "true");
		await expect(current).toHaveLength(1);
		await expect(
			within(current[0] ?? document.body).getByRole("link", {
				name: /^Packaging work for review/u,
			}),
		).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { competencies: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No competencies yet")).toBeVisible();
		await expect(
			canvas.getByText("A workspace admin adds competencies on Learning."),
		).toBeVisible();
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

export const LoadFailed = meta.story({
	args: {
		competencies: [],
		state: {
			status: "error",
			pending: false,
			error: null,
			onRetry: fn(),
		},
	},
	play: async ({ args: { state }, canvas }) => {
		await expect(canvas.getByText("We could not load the competencies")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(state.status === "error" && state.onRetry).toHaveBeenCalledOnce();
	},
});

export const LongText = meta.story({
	args: {
		competencies: [
			{
				key: "long",
				name: "Keeping a change that touches the database migration, the API contract and three clients small enough that one reviewer can hold all of it",
				summary:
					"Hand over a change that a reviewer can read, place and decide on. The work can touch several layers at once. The order in which a reviewer reads them decides whether they follow the intention or only the files.",
				icon: null,
				color: "rose",
				outcomes: [
					{
						key: "long-outcome",
						name: "I can say in one sentence what a change does, also when it touches the database migration, the API contract and three clients",
					},
				],
			},
		],
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const OnAPhone = meta.story({
	args: { other },
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
