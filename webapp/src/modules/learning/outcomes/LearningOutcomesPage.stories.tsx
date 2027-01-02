import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { LearningOutcome } from "@/api/types.gen";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { exampleOutcomes } from "@/modules/learning/entry/learning-examples";
import { storyEntryLink, LearningTabs } from "@/modules/learning/entry/learning-story";
import { LearningOutcomesPage } from "./LearningOutcomesPage";

const meta = preview.meta({
	component: LearningOutcomesPage,
	parameters: { layout: "fullscreen", chromatic: { viewports: [390, 1440] } },
	decorators: [
		(Story) => (
			<LearningTabs open="Outcomes">
				<Story />
			</LearningTabs>
		),
		withStandardPage,
	],
	tags: ["page"],
	args: {
		state: { status: "ready", outcomes: exampleOutcomes },
		inFocus: new Set(["narrow-a-bug-down-to-its-cause"]),
		search: "",
		onSearchChange: fn(),
		entryLink: storyEntryLink,
	},
	argTypes: { state: { control: false }, inFocus: { control: false } },
	render: ({ search, onSearchChange, ...args }) => (
		<Stateful initial={search}>
			{(value, setValue) => (
				<LearningOutcomesPage
					{...args}
					search={value}
					onSearchChange={(next) => {
						onSearchChange(next);
						setValue(next);
					}}
				/>
			)}
		</Stateful>
	),
});

/**
 * Each competency with what someone can learn, from easy to hard. One outcome stands under two
 * competencies. A competency without learning outcomes shows what helps with it directly.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const testing = canvas.getByRole("region", { name: "Testing your changes" });
		const outcomes = within(testing).getAllByRole("listitem");
		await expect(outcomes.map((row) => within(row).getByRole("link").textContent)).toStrictEqual([
			expect.stringContaining("Choose the few cases that would find a mistake"),
			expect.stringContaining("Tell what a passing test run proves"),
			expect.stringContaining("Narrow a bug down to its cause"),
			expect.stringContaining("Find out why a test fails only sometimes"),
		]);
		// The practices of this competency are on its page. Here they would hide the outcomes.
		await expect(within(testing).queryByText("Keep the test suite honest")).toBeNull();
		await expect(canvas.getAllByText("In focus")).toHaveLength(2);
		await expect(
			within(canvas.getByRole("region", { name: "Communicating in the open" })).getByRole("link", {
				name: /^Ask questions a teammate can answer.*Practice$/u,
			}),
		).toHaveAttribute("href", "#asks-answerable-questions");
	},
});

/** A search for an outcome keeps the competencies that it belongs to. */
export const Search = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.type(canvas.getByRole("searchbox", { name: "Search outcomes" }), "cause bug");
		await expect(args.onSearchChange).toHaveBeenLastCalledWith("cause bug");
		await expect(canvas.getAllByRole("link", { name: /^Narrow a bug/u })).toHaveLength(2);
		await expect(canvas.queryByText("Choose the few cases that would find a mistake")).toBeNull();
		await expect(canvas.queryByRole("region", { name: "Communicating in the open" })).toBeNull();
	},
});

/** A search for a competency keeps all of its outcomes. */
export const SearchForACompetency = meta.story({
	args: { search: "testing your" },
	play: async ({ canvas }) => {
		await expect(
			within(canvas.getByRole("region", { name: "Testing your changes" })).getAllByRole("listitem"),
		).toHaveLength(4);
	},
});

/** The button leaves with the result, so the focus goes to the search. */
export const NothingFound = meta.story({
	args: { search: "woodwork" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show all outcomes" }));
		await expect(canvas.getByRole("searchbox", { name: "Search outcomes" })).toHaveFocus();
		await expect(canvas.getByRole("region", { name: "Testing your changes" })).toBeVisible();
	},
});

/** Learning outcomes that belong to no competency come last. */
export const WithoutACompetency = meta.story({
	args: {
		state: {
			status: "ready",
			outcomes: exampleOutcomes
				.filter(({ type }) => type === "LEARNING_OUTCOME")
				.map((outcome) => ({ ...outcome, helpsWith: [] })),
		},
	},
	play: async ({ canvas }) => {
		await expect(
			within(canvas.getByRole("region", { name: "More to learn" })).getAllByRole("listitem"),
		).toHaveLength(4);
	},
});

/** A new workspace. Without a list, there is nothing to search. */
export const Empty = meta.story({
	args: { state: { status: "ready", outcomes: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No outcomes here yet")).toBeVisible();
		await expect(canvas.queryByRole("searchbox")).toBeNull();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadError = meta.story({
	args: {
		state: { status: "error", error: new Error("offline"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not load the outcomes");
	},
});

const LONG =
	"Explain what a change does to everyone who depends on it, now and in the next release";
const longOutcomes: LearningOutcome[] = exampleOutcomes.map((outcome) => ({
	...outcome,
	name: `${LONG}: ${outcome.name}`,
	summary: `${outcome.summary} `.repeat(3).trim(),
	helpedBy: outcome.helpedBy.map((ref) => ({ ...ref, name: `${LONG}: ${ref.name}` })),
}));

export const LongTextOnAPhone = meta.story({
	args: { state: { status: "ready", outcomes: longOutcomes } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });
