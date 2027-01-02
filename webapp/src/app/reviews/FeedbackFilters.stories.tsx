import { useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { STORY_PRACTICES } from "@/modules/reviews/history/lists/story-scope-fixtures";

import { Button } from "@/components/ui/button";
import { WorkOptionsContext } from "@/domain/items/work-options";
import { withStandardPage } from "@/stories/decorators";
import { kinds } from "@/stories/integrations/examples";
import { StatefulPatch } from "@/stories/stateful";

import { FeedbackFilters, type FeedbackFiltersProps } from "./FeedbackFilters";

import { clearedFeedbackFilter } from "@/modules/mentoring/conversations/feedback/delivery/feedback-filter";
import { clearedScope } from "@/modules/reviews/history/review-scope";
import type { FeedbackSearch } from "./feedback-search";

const UNFILTERED = {
	state: undefined,
	destination: undefined,
	withheldFamily: undefined,
} satisfies FeedbackSearch;

/**
 * The Feedback list's toolbar, on its own. It reports a patch and renders what it is given; which
 * rows come back is the route's business, so every state here is a `search` value rather than a
 * response.
 */
const meta = preview.meta({
	component: FeedbackFilters,
	parameters: { layout: "fullscreen", chromatic: { viewports: [320, 1440] } },
	decorators: [withStandardPage],
	args: {
		search: UNFILTERED,
		onPatch: fn(),
		onReset: fn(),
		onClearScope: fn(),
		practices: STORY_PRACTICES,
		total: 11,
	},
	// Controlled: `selected` on every facet comes back through the same `search` the choice is
	// reported on, so a frozen value would leave the whole toolbar looking dead.
	render: (args) => (
		<StatefulPatch<FeedbackSearch> initial={args.search}>
			{(search, patch) => (
				<FeedbackFilters
					{...args}
					search={search}
					onPatch={(next) => {
						patch(next);
						args.onPatch(next);
					}}
					onReset={() => {
						patch(clearedFeedbackFilter());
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

/** Nothing set: no Reset, and the count is the whole list rather than what survived a filter. */
export const Unfiltered = meta.story({
	play: async ({ canvas }) => {
		canvas.getByText("11 pieces of feedback.");
		await expect(canvas.queryByRole("button", { name: "Clear" })).not.toBeInTheDocument();
	},
});

/** Reset appears as soon as anything is set, and the count changes its wording with it. */
export const FilteredCountReadsDifferently = meta.story({
	args: {
		search: { ...UNFILTERED, state: ["DELIVERED"] },
		total: 3,
	},
	play: async ({ canvas }) => {
		canvas.getByText("3 pieces of feedback match your filters.");
		canvas.getByRole("button", { name: "Clear" });
	},
});

/** One row of feedback is still a sentence that agrees with itself. */
export const ExactlyOneMatch = meta.story({
	args: {
		search: { ...UNFILTERED, state: ["DELIVERED"] },
		total: 1,
	},
	play: async ({ canvas }) => {
		canvas.getByText("1 piece of feedback matches your filters.");
	},
});

export const ReportsAChosenDelivery = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Delivery" }));
		const listbox = await screen.findByRole("listbox", { name: "Delivery options" });
		await userEvent.click(await within(listbox).findByRole("option", { name: /^Delivered/u }));
		await expect(args.onPatch).toHaveBeenCalledWith({ state: ["DELIVERED"] });
	},
});

/** Below `sm` the facet chips collapse to a count, so the applied values need their own pill row. */
export const Mobile = meta.story({
	args: {
		search: { ...UNFILTERED, state: ["DELIVERED", "WITHHELD"] },
		total: 7,
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await canvas.findByTitle("Delivery: Delivered");
	},
});

export const ReportsAChosenPractice = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Practice" }));
		const listbox = await screen.findByRole("listbox", { name: "Practice options" });
		await userEvent.click(
			await within(listbox).findByRole("option", { name: /Thin controllers/u }),
		);
		await expect(args.onPatch).toHaveBeenCalledWith({ practiceSlug: ["thin-controllers"] });
	},
});

/** Arriving from a practice's count, the practice reads as a pill at every width and clears there. */
export const APracticeOnAPhone = meta.story({
	args: {
		search: { ...UNFILTERED, practiceSlug: ["thin-controllers"] },
		total: 3,
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas, userEvent }) => {
		canvas.getByText("3 pieces of feedback match your filters.");
		await canvas.findByTitle("Practice: Thin controllers");
		await userEvent.click(canvas.getByLabelText("Clear practice filter (Thin controllers)"));
		await expect(args.onPatch).toHaveBeenCalledWith({ practiceSlug: undefined });
		await expect(canvas.queryByTitle("Practice: Thin controllers")).not.toBeInTheDocument();
	},
});

/** Feedback filters by the kind of work, which its pill names in the words of the tool. */
export const NativeWorkFilter = meta.story({
	args: { search: { ...UNFILTERED, itemKind: "github.pull_request" }, total: 3 },
	decorators: [
		(Story) => (
			<WorkOptionsContext value={kinds}>
				<Story />
			</WorkOptionsContext>
		),
	],
	play: async ({ args, canvas, userEvent }) => {
		const clear = canvas.getByRole("button", { name: "Clear kind filter (Pull requests)" });
		await expect(clear).toBeVisible();
		await expect(canvas.queryByText("Not applied on this list")).toBeNull();
		await userEvent.click(clear);
		await expect(args.onPatch).toHaveBeenCalledWith({ itemKind: undefined });
	},
});

/** The practices are still on their way, so the facet is disabled rather than offering nothing. */
export const WhileThePracticesLoad = meta.story({
	args: { practices: { options: [], status: "pending" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Practice" })).toBeDisabled();
	},
});

/** The toolbar with its practices still on their way, and a button that lets them arrive. */
function ArrivingPractices(props: FeedbackFiltersProps) {
	const [loading, setLoading] = useState(true);
	return (
		<>
			<FeedbackFilters
				{...props}
				practices={loading ? { options: [], status: "pending" } : props.practices}
			/>
			<Button onClick={() => setLoading(false)}>Load the practices</Button>
		</>
	);
}

/** The practices arrive while the reader is already at the toolbar, so no control may move. */
export const ThePracticesArrive = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => <ArrivingPractices {...args} />,
	play: async ({ canvas, userEvent }) => {
		const load = canvas.getByRole("button", { name: "Load the practices" });
		const controls = [...canvas.getAllByRole("combobox"), ...canvas.getAllByRole("button")];
		const places = () =>
			controls.map((control) => {
				const { left, top, width, height } = control.getBoundingClientRect();
				return { control: control.textContent, left, top, width, height };
			});
		const before = places();
		await userEvent.click(load);
		await canvas.findByRole("switch", { name: /\(\d+ hidden\)$/u });
		await expect(places()).toEqual(before);
	},
});

/** On a phone the row wraps, and the practices still push nothing onto another line. */
export const ThePracticesArriveOnAPhone = ThePracticesArrive.extend({
	globals: { viewport: { value: "reflow" } },
});

export const ThePracticesCouldNotBeLoaded = meta.story({
	args: { practices: { options: [], status: "error" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Practice" }));
		await screen.findByText("We could not load practices");
	},
});

export const NothingMatches = meta.story({
	args: { search: { ...UNFILTERED, state: ["FAILED"] }, total: 0 },
	play: async ({ canvas }) => {
		canvas.getByText("0 pieces of feedback match your filters.");
	},
});

// The time order is the shared scope's: it sits above the tabs, Reset keeps it, "Clear scope" ends it.
export const SortIsNotAFilter = meta.story({
	args: {
		search: { ...UNFILTERED, state: ["AWAITING_APPROVAL"] },
		total: 3,
	},
	play: async ({ args, canvas, userEvent }) => {
		const scope = canvas.getByRole("group", { name: "Scope" });
		const sort = within(scope).getByRole("combobox", { name: /Sort/u });
		await expect(
			within(canvas.getByRole("group", { name: "Filters" })).queryByRole("combobox", {
				name: /Sort/u,
			}),
		).toBeNull();
		await expect(sort).toHaveTextContent("Newest first");
		await expect(within(scope).queryByRole("button", { name: "Clear scope" })).toBeNull();
		await userEvent.click(sort);
		await userEvent.click(await screen.findByRole("option", { name: "Oldest first" }));
		await expect(args.onPatch).toHaveBeenCalledWith({ order: "OLDEST" });
		// The leaving popup still blocks the pointer under a loaded test pool, so Reset waits for it.
		await waitFor(async () => expect(screen.queryByRole("listbox")).not.toBeInTheDocument());

		await userEvent.click(canvas.getByRole("button", { name: "Clear" }));
		await expect(sort).toHaveTextContent("Oldest first");

		await userEvent.click(sort);
		await userEvent.click(await screen.findByRole("option", { name: "Newest first" }));
		await expect(args.onPatch).toHaveBeenLastCalledWith({ order: undefined });
		await waitFor(async () => expect(screen.queryByRole("listbox")).not.toBeInTheDocument());

		await userEvent.click(sort);
		await userEvent.click(await screen.findByRole("option", { name: "Oldest first" }));
		await waitFor(async () => expect(screen.queryByRole("listbox")).not.toBeInTheDocument());
		await userEvent.click(within(scope).getByRole("button", { name: "Clear scope" }));
		await expect(args.onClearScope).toHaveBeenCalled();
		await expect(sort).toHaveTextContent("Newest first");
	},
});

export const SharedDestinations = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Destination" }));
		const options = within(await screen.findByRole("listbox", { name: "Destination options" }));
		await options.findByRole("option", { name: /On the work/u });
		options.getByRole("option", { name: /On the practice page/u });
		await expect(options.queryByRole("option", { name: /conversation/iu })).toBeNull();
	},
});

export const EveryFacetInOneRow = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		canvas.getByRole("combobox", { name: "Delivery" });
		canvas.getByRole("combobox", { name: "Destination" });
		canvas.getByRole("combobox", { name: /Sort/u });
		await expect(canvas.queryByRole("button", { name: /More filters/u })).toBeNull();
		await userEvent.click(canvas.getByRole("combobox", { name: "Why withheld" }));
		const listbox = await screen.findByRole("listbox", { name: "Why withheld options" });
		await userEvent.click(await within(listbox).findByRole("option", { name: /Housekeeping/u }));
		await expect(args.onPatch).toHaveBeenCalledWith({ withheldFamily: ["HOUSEKEEPING"] });
	},
});
