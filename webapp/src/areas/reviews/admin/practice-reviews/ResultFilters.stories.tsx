import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { StatefulPatch } from "@/stories/stateful";

import { practiceGroups, workspacePractices } from "./fixtures";
import { clearedResultFacets, ResultFilters } from "./ResultFilters";
import { clearedScope } from "./review-scope";
import type { ResultsSearch } from "./review-search";
import { STORY_GROUPS, STORY_PRACTICES } from "./story-scope-sources";

const UNFILTERED = {
	outcome: undefined,
	severity: undefined,
} satisfies ResultsSearch;

const meta = preview.meta({
	component: ResultFilters,
	parameters: { layout: "fullscreen", chromatic: { viewports: [320, 1440] } },
	decorators: [withStandardPage],
	args: {
		search: UNFILTERED,
		onPatch: fn(),
		onReset: fn(),
		onClearScope: fn(),
		groups: STORY_GROUPS,
		practices: STORY_PRACTICES,
		total: 12,
	},
	render: (args) => (
		<StatefulPatch<ResultsSearch> initial={args.search}>
			{(search, patch) => (
				<ResultFilters
					{...args}
					search={search}
					onPatch={(next) => {
						patch(next);
						args.onPatch(next);
					}}
					onReset={() => {
						patch(clearedResultFacets());
						args.onReset();
					}}
					onClearScope={() => {
						patch(clearedScope());
						args.onClearScope();
					}}
				/>
			)}
		</StatefulPatch>
	),
});

export const Unfiltered = meta.story({
	play: async ({ canvas }) => {
		canvas.getByText("12 observations.");
		await expect(canvas.queryByRole("button", { name: "Reset" })).not.toBeInTheDocument();
	},
});

export const FilteredCountReadsDifferently = meta.story({
	args: {
		search: { ...UNFILTERED, severity: ["MAJOR"] },
		total: 2,
	},
	play: async ({ canvas }) => {
		canvas.getByText("2 observations match your filters.");
		canvas.getByRole("button", { name: "Reset" });
	},
});

export const ReportsAChosenSeverity = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("button", { name: /More filters/u })).toBeNull();
		await userEvent.click(canvas.getByRole("combobox", { name: "Severity" }));
		const listbox = await screen.findByRole("listbox", { name: "Severity options" });
		await userEvent.click(await within(listbox).findByRole("option", { name: /Major/u }));
		await expect(args.onPatch).toHaveBeenCalledWith({ severity: ["MAJOR"] });
	},
});

// "Most actionable first" follows the shared time order in the scope bar's select, as this list's own.
export const OwnOrderAfterTheTimeOrder = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const scope = canvas.getByRole("group", { name: "Applies to every tab" });
		await userEvent.click(within(scope).getByRole("combobox", { name: /Sort/u }));
		const options = await screen.findAllByRole("option");
		await expect(options.map((option) => option.textContent)).toStrictEqual([
			"Newest first",
			"Oldest first",
			"Most actionable first",
		]);
		await userEvent.click(await screen.findByRole("option", { name: "Oldest first" }));
		await expect(args.onPatch).toHaveBeenCalledWith({ order: "OLDEST" });
	},
});

// Sorting does not narrow the list, so Reset must preserve it.
export const SortIsNotAFilter = meta.story({
	args: {
		search: { ...UNFILTERED, severity: ["MAJOR"] },
		total: 2,
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: /Sort/u }));
		await userEvent.click(await screen.findByRole("option", { name: "Most actionable first" }));
		await expect(args.onPatch).toHaveBeenCalledWith({ order: "ACTIONABILITY" });

		await userEvent.click(canvas.getByRole("button", { name: "Reset" }));
		await expect(canvas.getByRole("combobox", { name: /Sort/u })).toHaveTextContent(
			"Most actionable first",
		);
	},
});

export const WhileTheCatalogueLoads = meta.story({
	args: {
		groups: { options: [], status: "pending" },
		practices: { options: [], status: "pending" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Group" })).toBeDisabled();
		await expect(canvas.getByRole("combobox", { name: "Practice" })).toBeDisabled();
	},
});

export const TheCatalogueCouldNotBeLoaded = meta.story({
	args: {
		groups: { options: [], status: "error" },
		practices: { options: [], status: "error" },
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Group" }));
		await screen.findByText("We could not load groups");
	},
});

export const Mobile = meta.story({
	args: {
		search: { ...UNFILTERED, severity: ["MAJOR"] },
		total: 2,
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await canvas.findByTitle("Severity: Major");
	},
});

export const UnassessedStatuses = meta.story({
	args: {
		search: {
			...UNFILTERED,
			outcome: ["DOES_NOT_APPLY", "COULD_NOT_DETERMINE"],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("combobox", { name: "Outcome" })).toHaveTextContent(
			/Does not apply\s*Could not determine/u,
		);
		await userEvent.click(canvas.getByRole("button", { name: "Reset" }));
		await expect(canvas.queryByRole("button", { name: "Reset" })).not.toBeInTheDocument();
	},
});

export const ReportsAChosenOutcome = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Outcome" }));
		const listbox = await screen.findByRole("listbox", { name: "Outcome options" });
		await userEvent.click(await within(listbox).findByRole("option", { name: /Not met/u }));
		await expect(args.onPatch).toHaveBeenCalledWith({ outcome: ["NOT_MET"] });
	},
});

export const AnOutcomeFromTheOverview = meta.story({
	args: {
		search: {
			...UNFILTERED,
			outcome: ["MET"],
		},
		total: 4,
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas, userEvent }) => {
		canvas.getByText("4 observations match your filters.");
		await canvas.findByTitle("Outcome: Met");
		await userEvent.click(canvas.getByLabelText("Clear outcome filter (Met)"));
		await expect(args.onPatch).toHaveBeenCalledWith({ outcome: undefined });
		await expect(canvas.queryByTitle("Outcome: Met")).not.toBeInTheDocument();
	},
});

export const OnlyResultsMarkedIncorrect = meta.story({
	args: {
		search: {
			markedIncorrect: true,
			...UNFILTERED,
		},
		total: 1,
	},
	play: async ({ args, canvas, userEvent }) => {
		canvas.getByText("1 observation matches your filters.");
		canvas.getByTitle("Marked incorrect: Only");
		canvas.getByRole("button", { name: "Reset" });
		await userEvent.click(
			canvas.getByRole("button", { name: "Clear marked incorrect filter (Only)" }),
		);
		await expect(args.onPatch).toHaveBeenCalledWith({ markedIncorrect: undefined });
		await expect(canvas.queryByTitle("Marked incorrect: Only")).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button", { name: "Reset" })).not.toBeInTheDocument();
	},
});

export const MarkOnAPhone = meta.story({
	args: { search: { ...UNFILTERED, markedIncorrect: true }, total: 2 },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("button", { name: "Disagreement" })).toBeNull();
		await canvas.findByTitle("Marked incorrect: Only");
		await userEvent.click(canvas.getByRole("button", { name: "Reset" }));
		await expect(args.onReset).toHaveBeenCalledTimes(1);
		await expect(canvas.queryByTitle("Marked incorrect: Only")).not.toBeInTheDocument();
	},
});

/** A developer's answer is theirs (ADR 0164), so no facet selects observations by a disagreement. */
export const NoDisagreementFacet = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /Disagree/u })).not.toBeInTheDocument();
	},
});

export const SetFacetShowsItsValue = meta.story({
	args: { search: { ...UNFILTERED, severity: ["MAJOR"] }, total: 2 },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Severity" })).toHaveTextContent("Major");
	},
});

export const ScopeCarriedFromAnotherTab = meta.story({
	args: {
		search: {
			...UNFILTERED,
			outcome: ["NOT_MET"],
			practiceSlug: [workspacePractices[0]?.slug ?? ""],
			from: "2026-09-01",
			to: "2026-09-10",
		},
		total: 3,
	},
	play: async ({ args, canvas, userEvent }) => {
		const scope = canvas.getByRole("group", { name: "Applies to every tab" });
		await expect(within(scope).getByRole("button", { name: /Recorded/u })).toHaveTextContent(
			"1 Sep – 10 Sep 2026",
		);

		await userEvent.click(canvas.getByRole("button", { name: "Reset" }));
		await expect(args.onReset).toHaveBeenCalledTimes(1);
		await waitFor(async () => expect(canvas.getByRole("group", { name: "Filters" })).toHaveFocus());
		await expect(within(scope).getByRole("button", { name: /Recorded/u })).toHaveTextContent(
			"1 Sep – 10 Sep 2026",
		);

		await userEvent.click(within(scope).getByRole("button", { name: "Clear scope" }));
		await expect(args.onClearScope).toHaveBeenCalledTimes(1);
		await waitFor(async () => expect(scope).toHaveFocus());
		await expect(
			within(scope).queryByRole("button", { name: "Clear scope" }),
		).not.toBeInTheDocument();
	},
});

export const AGroupNarrowsThePractices = meta.story({
	args: { search: { ...UNFILTERED, groupSlug: [practiceGroups[0]?.slug ?? ""] } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Practice" }));
		const listbox = await screen.findByRole("listbox", { name: "Practice options" });
		const offered = await within(listbox).findAllByRole("option");
		const inGroup = workspacePractices.filter(
			(practice) => practice.groupSlug === practiceGroups[0]?.slug,
		);
		await expect(offered).toHaveLength(inGroup.length);
	},
});

export const TurnedOffPracticesHidden = meta.story({
	args: {
		practices: {
			...STORY_PRACTICES,
			options: STORY_PRACTICES.options.map((option) =>
				option.value === "thin-controllers" ? { ...option, turnedOff: true } : option,
			),
		},
	},
	play: async ({ canvas, userEvent }) => {
		const practice = canvas.getByRole("combobox", { name: "Practice" });
		await userEvent.click(practice);
		const hiding = await screen.findByRole("listbox", { name: "Practice options" });
		await expect(within(hiding).queryByRole("option", { name: /Thin controllers/u })).toBeNull();
		await userEvent.keyboard("{Escape}");
		await expect(practice).toHaveFocus();

		// The keyboard reaches the switch without opening the list: past the date and the order.
		await userEvent.tab();
		await userEvent.tab();
		await userEvent.tab();
		const show = canvas.getByRole("switch", {
			name: /^Show turned-off practices \(\d+ hidden\)$/u,
		});
		await expect(show).toHaveFocus();
		await userEvent.keyboard(" ");
		await expect(show).toBeChecked();
		await expect(show).toHaveAccessibleName("Show turned-off practices");

		await userEvent.click(practice);
		const showing = await screen.findByRole("listbox", { name: "Practice options" });
		await within(showing).findByRole("option", { name: /Thin controllers/u });
	},
});

// An unavailable selected practice must remain visible so the reader can clear it.
export const ChosenTurnedOffPracticeStays = meta.story({
	args: {
		search: { ...UNFILTERED, practiceSlug: ["thin-controllers"] },
		practices: {
			...STORY_PRACTICES,
			options: STORY_PRACTICES.options.map((option) =>
				option.value === "thin-controllers" ? { ...option, turnedOff: true } : option,
			),
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Practice" }));
		const options = await screen.findByRole("listbox", { name: "Practice options" });
		await within(options).findByRole("option", { name: /Thin controllers/u });
	},
});
