import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { reviewItem } from "@/areas/reviews/practice-trace/fixtures";
import { WorkOptionsContext } from "@/lib/work-options";
import { kinds } from "@/stories/integrations/examples";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { precedes } from "@/test/dom";

import { PracticeReviewsLayout } from "./PracticeReviewsLayout";
import { ResultFilters } from "./ResultFilters";
import type { ResultsSearch } from "./review-search";
import { ReviewScopeFilters } from "./ReviewScopeFilters";
import { ReviewSelectionBar } from "./ReviewSelectionBar";
import { STORY_GROUPS, STORY_PRACTICES } from "./story-scope-sources";

const meta = preview.meta({
	component: PracticeReviewsLayout,
	parameters: {
		layout: "fullscreen",
		chromatic: { viewports: [320, 1440] },
	},
	args: {
		workspaceSlug: "demo",
		children: <p className="text-sm text-muted-foreground">The section renders here.</p>,
	},
	argTypes: { children: { control: false } },
	decorators: [withStandardPage],
});

const UNFILTERED: ResultsSearch = { outcome: undefined, severity: undefined };

const SCOPED: ResultsSearch = {
	...UNFILTERED,
	practiceSlug: [STORY_PRACTICES.options[0]?.value ?? ""],
	from: "2026-09-01",
	to: "2026-09-10",
};

function ResultsTab({ search }: { search: ResultsSearch }) {
	return (
		<section aria-label="Practice observations" className="space-y-4">
			<ResultFilters
				search={search}
				onPatch={fn()}
				onReset={fn()}
				onClearScope={fn()}
				groups={STORY_GROUPS}
				practices={STORY_PRACTICES}
				total={7}
			/>
			<p className="text-sm text-muted-foreground">The observations render here.</p>
		</section>
	);
}

const TRACKING = (
	<ReviewSelectionBar
		kind="review"
		name={{
			status: "ready",
			name: "Review of Hephaestus#1423 · 5 October, 2:02 pm",
			reference: reviewItem.reference,
			time: "5 October, 2:02 pm",
		}}
		trace={{ kind: "review", id: "11111111-1111-1111-1111-111111111111" }}
		onClear={fn()}
	/>
);

/** The tabs, the row of the scope below them, and the tab's own filters, in document order. */
function layoutOf(canvas: StoryContext["canvas"]) {
	const scope = canvas.getByRole("group", { name: "Applies to every list" });
	const sections = canvas.getByRole("navigation", { name: "Reviews" });
	const filters = canvas.getByRole("group", { name: "Filters" });
	return { scope, sections, filters };
}

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Reviews");
		const sections = within(canvas.getByRole("navigation", { name: "Reviews" }));
		await expect(sections.getAllByRole("link").map((link) => link.textContent)).toEqual([
			"Overview",
			"All reviews",
			"Observations",
			"Problems",
			"Settings",
		]);
		await expect(sections.getByRole("link", { name: "All reviews" })).toHaveAttribute(
			"href",
			"/w/demo/admin/practices/reviews",
		);
		canvas.getByText("The section renders here.");
	},
});

export const ScopeBelowTheTabs = meta.story({
	args: { children: <ResultsTab search={UNFILTERED} /> },
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/results" } },
	play: async ({ canvas }) => {
		const { scope, sections, filters } = layoutOf(canvas);
		await expect(precedes(sections, scope)).toBe(true);
		await expect(precedes(scope, filters)).toBe(true);
		canvas.getByText("Applies to every list");
		for (const name of ["Group", "Practice"]) {
			within(scope).getByRole("combobox", { name });
		}
		within(scope).getByRole("button", { name: "Recorded" });
		// The time order follows the date it orders by, so it holds for every list.
		await expect(within(scope).getByRole("combobox", { name: /Sort/u })).toHaveTextContent(
			"Newest first",
		);
		await expect(within(filters).queryByRole("combobox", { name: /Sort/u })).toBeNull();
		within(filters).getByRole("combobox", { name: "Outcome" });
		within(filters).getByRole("combobox", { name: "Severity" });
		within(filters).getByText("7 observations.");
		// No scope is set, so there is nothing to clear.
		await expect(
			within(scope).queryByRole("button", { name: "Clear scope" }),
		).not.toBeInTheDocument();
	},
});

/**
 * A scope and a tracked record: "Clear scope", the tracked review, "Stop tracking" and "Show trace"
 * are all in the row below the tabs. The tab's own filters come after it.
 */
export const ScopeAndTracking = meta.story({
	args: { children: <ResultsTab search={SCOPED} />, selection: TRACKING },
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/results" } },
	play: async ({ canvas }) => {
		const { scope, sections, filters } = layoutOf(canvas);
		await expect(precedes(sections, scope)).toBe(true);
		within(scope).getByRole("button", { name: "Clear scope" });
		await expect(within(scope).getByRole("button", { name: /Recorded/u })).toHaveTextContent(
			"1 Sep – 10 Sep 2026",
		);
		const tracking = within(scope).getByRole("group", { name: "Selection" });
		within(tracking).getByText("Hephaestus#1423");
		within(tracking).getByRole("button", { name: /^Stop tracking/u });
		within(tracking).getByRole("link", { name: "Show trace" });
		await expect(
			within(filters).queryByRole("button", { name: "Clear scope" }),
		).not.toBeInTheDocument();
	},
});

/**
 * Oldest first, chosen on another tab: the order comes with the scope, and "Clear scope" offers to
 * put it back although no part of the scope narrows the list.
 */
export const OldestFirstFromTheScope = meta.story({
	args: { children: <ResultsTab search={{ ...UNFILTERED, order: "OLDEST" }} /> },
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/results" } },
	play: async ({ canvas }) => {
		const { scope } = layoutOf(canvas);
		await expect(within(scope).getByRole("combobox", { name: /Sort/u })).toHaveTextContent(
			"Oldest first",
		);
		within(scope).getByRole("button", { name: "Clear scope" });
	},
});

/**
 * The overview applies none of the scope. The scope it keeps for the next tab shows in the same row
 * below the tabs, as muted pills, and so does the tracked record.
 */
export const OverviewKeepsTheScope = meta.story({
	args: {
		children: (
			<ReviewScopeFilters
				tab="overview"
				scope={{
					practiceSlug: [STORY_PRACTICES.options[0]?.value ?? ""],
					from: "2026-09-01",
					to: "2026-09-10",
				}}
				onChange={fn()}
				onClear={fn()}
				dateTitle="Dates"
				groups={STORY_GROUPS}
				practices={STORY_PRACTICES}
				notAppliedNote="Not applied on the overview"
			/>
		),
		selection: TRACKING,
	},
	play: async ({ canvas }) => {
		const scope = canvas.getByRole("group", { name: "Applies to every list" });
		await expect(precedes(canvas.getByRole("navigation", { name: "Reviews" }), scope)).toBe(true);
		await expect(within(scope).getAllByText("Not applied on the overview")).toHaveLength(2);
		within(scope).getByRole("button", { name: "Clear scope" });
		within(scope).getByRole("group", { name: "Selection" });
		// The overview has no control for a part it does not apply.
		await expect(
			within(scope).queryByRole("button", { name: /^(?:Group|Practice)\b/u }),
		).toBeNull();
	},
});

export const SharedWorkFilter = meta.story({
	args: { children: <ResultsTab search={{ ...UNFILTERED, itemKind: "scm.pull_request" }} /> },
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/results" } },
	decorators: [
		(Story) => (
			<WorkOptionsContext value={kinds}>
				<Story />
			</WorkOptionsContext>
		),
	],
	play: async ({ canvas }) => {
		const { scope } = layoutOf(canvas);
		await expect(
			within(scope).getByRole("button", {
				name: "Clear kind filter (Pull requests and merge requests)",
			}),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Reflow = meta.story({
	args: { children: <ResultsTab search={SCOPED} />, selection: TRACKING },
	parameters: {
		chromatic: { viewports: [320] },
		router: { initialUrl: "/w/demo/admin/practices/reviews/results" },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const { scope, sections } = layoutOf(canvas);
		await expect(precedes(sections, scope)).toBe(true);
		await expectNoPageOverflow();
	},
});

/**
 * The router marks the section at the current address, and the tab's bar and weight follow that
 * mark; a section is a link, never a `tab`.
 */
export const CurrentSection = meta.story({
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/problems" } },
	play: async ({ canvas }) => {
		const sections = within(canvas.getByRole("navigation", { name: "Reviews" }));
		await expect(sections.getByRole("link", { name: "Problems" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		// Overview's address is a prefix of every other section's, so it is the one a fuzzy match would
		// also mark.
		for (const name of ["Overview", "All reviews", "Observations", "Settings"]) {
			await expect(sections.getByRole("link", { name })).not.toHaveAttribute("aria-current");
		}
		await expect(sections.queryByRole("tab")).not.toBeInTheDocument();
	},
});

/**
 * Each list tab carries how many it holds under the shared scope, with thousands separated and
 * figures of one width, so the counts line up as they change. A screen reader hears "All reviews, 1,688".
 * The overview and the settings are not lists and have no count.
 */
export const TabCounts = meta.story({
	args: {
		children: <ResultsTab search={SCOPED} />,
		counts: { reviews: 1688, results: 13_308, problems: 4210 },
	},
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/results" } },
	play: async ({ canvas }) => {
		const sections = within(canvas.getByRole("navigation", { name: "Reviews" }));
		await expect(sections.getAllByRole("link").map((link) => link.textContent)).toEqual([
			"Overview",
			"All reviews 1,688",
			"Observations 13,308",
			"Problems 4,210",
			"Settings",
		]);
		await expect(sections.getByRole("link", { name: "Observations, 13,308" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		sections.getByRole("link", { name: "All reviews, 1,688" });
		sections.getByRole("link", { name: "Problems, 4,210" });
		await expect(sections.getByText("13,308")).toHaveClass("tabular-nums");
	},
});

/** The counts arrive after the tabs. A count of up to three digits moves none of them. */
export const TabCountsLoading = meta.story({
	args: { counts: { results: 0 } },
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/results" } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas, mount }) => {
		await mount();
		await document.fonts.ready;
		const navigation = () => canvas.getByRole("navigation", { name: "Reviews" });
		const bounds = () =>
			[navigation(), ...within(navigation()).getAllByRole("link")].map((element) => {
				const { x, y, width, height } = element.getBoundingClientRect();
				// Text widths differ by fractions of a pixel between two renders.
				return [x, y, width, height].map(Math.round);
			});
		const sections = within(navigation());
		sections.getByRole("link", { name: "All reviews" });
		sections.getByRole("link", { name: "Observations, 0" });
		sections.getByRole("link", { name: "Problems" });
		const loadingBounds = bounds();

		await mount(
			<PracticeReviewsLayout {...args} counts={{ reviews: 0, results: 308, problems: 42 }} />,
		);
		within(navigation()).getByRole("link", { name: "Observations, 308" });
		await expect(bounds()).toEqual(loadingBounds);
		await expectNoPageOverflow();
	},
});

/** Feedback reads the reviews and belongs to Mentoring, so its page has the name and tabs of Mentoring. */
export const FeedbackOfMentoring = meta.story({
	args: { entry: "sent-feedback", counts: { reviews: 1688, feedback: 1_234_567 } },
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/feedback" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Mentoring");
		const tabs = within(canvas.getByRole("navigation", { name: "Mentoring" }));
		const feedback = tabs.getByRole("link", { name: "Feedback, 1.23M" });
		await expect(feedback).toHaveAttribute("aria-current", "page");
		await expect(feedback).toHaveAccessibleDescription("1,234,567");
		await expect(tabs.getByRole("link", { name: "Plans" })).toHaveAttribute(
			"href",
			"/w/demo/admin/mentoring-plans",
		);
	},
});

/** At 320px the counted tabs wrap, with no sideways scroll. */
export const TabCountsReflow = meta.story({
	args: {
		children: <ResultsTab search={SCOPED} />,
		counts: { reviews: 1688, results: 13_308, problems: 4210 },
	},
	parameters: {
		chromatic: { viewports: [320] },
		router: { initialUrl: "/w/demo/admin/practices/reviews/results" },
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
