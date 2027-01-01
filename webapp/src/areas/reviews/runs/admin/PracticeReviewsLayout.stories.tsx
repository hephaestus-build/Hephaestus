import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { reviewItem } from "@/areas/reviews/runs/trace/fixtures";
import { WorkOptionsContext } from "@/domain/items/work-options";
import { kinds } from "@/stories/integrations/examples";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { precedes } from "@/test/dom";

import { CheckFilters } from "./CheckFilters";
import { PracticeReviewsLayout } from "./PracticeReviewsLayout";
import type { ChecksSearch } from "./review-search";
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

const UNFILTERED: ChecksSearch = { outcome: undefined, severity: undefined };

const SCOPED: ChecksSearch = {
	...UNFILTERED,
	practiceSlug: [STORY_PRACTICES.options[0]?.value ?? ""],
	from: "2026-09-01",
	to: "2026-09-10",
};

function ResultsTab({ search }: { search: ChecksSearch }) {
	return (
		<section aria-label="Practice checks" className="space-y-4">
			<CheckFilters
				search={search}
				onPatch={fn()}
				onReset={fn()}
				onClearScope={fn()}
				groups={STORY_GROUPS}
				practices={STORY_PRACTICES}
				total={7}
			/>
			<p className="text-sm text-muted-foreground">The checks render here.</p>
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
			"All reviews",
			"Checks",
			"Findings",
			"Feedback",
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
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/checks" } },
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
		within(filters).getByText("7 checks.");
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
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/checks" } },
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
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/checks" } },
	play: async ({ canvas }) => {
		const { scope } = layoutOf(canvas);
		await expect(within(scope).getByRole("combobox", { name: /Sort/u })).toHaveTextContent(
			"Oldest first",
		);
		within(scope).getByRole("button", { name: "Clear scope" });
	},
});

export const NativeWorkFilter = meta.story({
	args: { children: <ResultsTab search={{ ...UNFILTERED, itemKind: "github.pull_request" }} /> },
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/checks" } },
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
				name: "Clear kind filter (Pull requests)",
			}),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Reflow = meta.story({
	args: { children: <ResultsTab search={SCOPED} />, selection: TRACKING },
	parameters: {
		chromatic: { viewports: [320] },
		router: { initialUrl: "/w/demo/admin/practices/reviews/checks" },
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
		await expect(sections.getByRole("link", { name: "Findings" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		// The address of All reviews is a prefix of every other list's, so it is the one a fuzzy match
		// would also mark.
		for (const name of ["All reviews", "Checks", "Feedback", "Settings"]) {
			await expect(sections.getByRole("link", { name })).not.toHaveAttribute("aria-current");
		}
		await expect(sections.queryByRole("tab")).not.toBeInTheDocument();
	},
});

/**
 * Each list tab carries how many it holds under the shared scope, with thousands separated and
 * figures of one width, so the counts line up as they change. A screen reader hears "All reviews, 1,688".
 * The settings are not a list and have no count.
 */
export const TabCounts = meta.story({
	args: {
		children: <ResultsTab search={SCOPED} />,
		counts: { reviews: 1688, checks: 13_308, problems: 4210 },
	},
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/checks" } },
	play: async ({ canvas }) => {
		const sections = within(canvas.getByRole("navigation", { name: "Reviews" }));
		await expect(sections.getAllByRole("link").map((link) => link.textContent)).toEqual([
			"All reviews 1,688",
			"Checks 13,308",
			"Findings 4,210",
			"Feedback",
			"Settings",
		]);
		await expect(sections.getByRole("link", { name: "Checks, 13,308" })).toHaveAttribute(
			"aria-current",
			"page",
		);
		sections.getByRole("link", { name: "All reviews, 1,688" });
		sections.getByRole("link", { name: "Findings, 4,210" });
		await expect(sections.getByText("13,308")).toHaveClass("tabular-nums");
	},
});

/** The counts arrive after the tabs. A count of up to three digits moves none of them. */
export const TabCountsLoading = meta.story({
	args: { counts: { checks: 0 } },
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/checks" } },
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
		sections.getByRole("link", { name: "Checks, 0" });
		sections.getByRole("link", { name: "Findings" });
		const loadingBounds = bounds();

		await mount(
			<PracticeReviewsLayout {...args} counts={{ reviews: 0, checks: 308, problems: 42 }} />,
		);
		within(navigation()).getByRole("link", { name: "Checks, 308" });
		await expect(bounds()).toEqual(loadingBounds);
		await expectNoPageOverflow();
	},
});

/** Feedback is one of the lists of Reviews, with its count beside the others. */
export const FeedbackList = meta.story({
	args: { counts: { reviews: 1688, feedback: 1_234_567 } },
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/feedback" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Reviews");
		const tabs = within(canvas.getByRole("navigation", { name: "Reviews" }));
		const feedback = tabs.getByRole("link", { name: "Feedback, 1.23M" });
		await expect(feedback).toHaveAttribute("aria-current", "page");
		await expect(feedback).toHaveAccessibleDescription("1,234,567");
		await expect(
			tabs.getAllByRole("link").map((tab) => tab.textContent.split(" ")[0]),
		).toStrictEqual(["All", "Checks", "Findings", "Feedback", "Settings"]);
	},
});

/** The overview is an entry of the sidebar, so it has its own title and no tabs of Reviews. */
export const Overview = meta.story({
	args: { overview: true },
	parameters: { router: { initialUrl: "/w/demo/admin/practices/reviews/overview" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1 })).toHaveTextContent("Overview");
		await expect(canvas.queryByRole("navigation", { name: "Reviews" })).toBeNull();
	},
});
