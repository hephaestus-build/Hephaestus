import preview from "#.storybook/preview";

import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import type { ResultList } from "@/api/types.gen";

import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import type { DetailStackEntry } from "@/components/layout/detail-drawer/detail-stack";
import { DetailDrawerHeader } from "@/components/layout/detail-drawer/DetailDrawerHeader";
import { DetailDrawerStack } from "@/components/layout/detail-drawer/DetailDrawerStack";
import { isOpenFeedback } from "@/components/practice-vocabulary/feedback-state-defs";
import { DrawerBody, DrawerTitle } from "@/components/ui/drawer";
import { Skeleton } from "@/components/ui/skeleton";
import { hasText } from "@/lib/text";
import { withPageBehind, withProvider } from "@/stories/decorators";
import { useFeedbackRatings } from "@/stories/feedback-ratings";
import { recordScrollIntoView } from "@/stories/motion-preference";
import { expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import {
	detailPractices,
	detailResult,
	listedResult,
	detailReviews,
	focusedChanges,
	metWithoutSummary,
	requestedCleanReview,
	unwrittenAbout,
} from "@/stories/practice-detail-story-mock-data";
import { ALL_FEEDBACK_CARDS } from "@/stories/practice-feedback-cards-story-mock-data";
import { bundledGuidance, bundledPractice } from "@/stories/practice-guidance-story-mock-data";
import {
	observationDetail,
	type PracticeLevelPartsInput,
	practiceLevelParts,
	practiceObservationParts,
	type PracticeObservationsInput,
} from "@/stories/practice-level-parts";
import { packagingGroup } from "@/stories/practice-profile-story-mock-data";
import { expectNoPanelOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";
import { daysBefore } from "@/stories/story-clock";
import { precedes } from "@/test/dom";

import { DEFAULT_PRACTICE_TAB, type PracticeTab } from "./feedback-search";
import { newestFirst } from "./practice-feedback-cards";
import { PracticeDetailLevel, type PracticeDetailLevelProps } from "./PracticeDetailLevel";

const readyFeed = {
	status: "ready",
	reviews: detailReviews,
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: fn(),
} satisfies PracticeObservationsInput["feed"];

/** The practice the preview fixtures write feedback about, both open and resolved. */
const describedPractice =
	detailPractices.find((practice) => practice.slug === "describe-what-and-why") ?? focusedChanges;

interface LevelState {
	stack: DetailStackEntry<"practice-group" | "practice">[];
	tab: PracticeTab;
	filter: NonNullable<PracticeObservationsInput["observationFilter"]>;
	/** The feedback card a link asked for, until the level lets go of it on arrival. */
	marked?: string;
}

/** The bundled picture and guide; the introduction's own states are `PracticeIntro`'s stories. */
const readyGuidance = {
	status: "ready",
	...bundledGuidance,
} satisfies PracticeLevelPartsInput["guidance"];

/** No search and the whole timeframe, as the level opens. */
const NO_OBSERVATION_FILTER = {} satisfies PracticeObservationsInput["observationFilter"];

/**
 * The level with its standing, guidance, Observations tab and timeframe drawn as the route draws
 * them, and the ratings held in story state, where the route keeps them on the server.
 */
function RatedLevel({
	guidance,
	neverApplied,
	feed,
	observationFilter = NO_OBSERVATION_FILTER,
	onObservationFilterChange,
	selectedObservation,
	renderObservation,
	skeletonRows,
	...props
}: PracticeDetailLevelProps & PracticeLevelPartsInput & PracticeObservationsInput) {
	const { ratingProps } = useFeedbackRatings();
	return (
		<PracticeDetailLevel
			{...props}
			{...practiceLevelParts({
				practice: props.practice,
				described: props.described,
				guidance,
				neverApplied,
			})}
			{...practiceObservationParts({
				practice: props.practice,
				feed,
				filter: observationFilter,
				onFilterChange: onObservationFilterChange,
				selected: selectedObservation,
				renderObservation,
				skeletonRows,
			})}
			ratingProps={ratingProps}
		/>
	);
}

/**
 * The route draws the level's standing, guidance and Observations tab from what it read; the
 * stories take what it reads, such as `guidance`, `feed` and the observation filter, and draw them
 * the same way.
 */
const meta = preview.type<{ args: PracticeLevelPartsInput & PracticeObservationsInput }>().meta({
	// A level slides in; the accessibility check reads it only once it has landed.
	play: async () => {
		await expect(await settledDrawerPanel()).toBeVisible();
	},
	component: PracticeDetailLevel,
	parameters: { layout: "fullscreen" },
	decorators: [withPageBehind, withProvider("GITHUB")],
	args: {
		pending: false,
		path: {
			behind: [
				{ label: "Practice profile", depth: 0 },
				{ label: packagingGroup.name, depth: 1 },
			],
			onClose: fn(),
		},
		practice: focusedChanges,
		guidance: readyGuidance,
		feed: readyFeed,
		// The render draws the tab from `feed` and the filter, as the route does; this is its shape.
		observations: practiceObservationParts({ feed: readyFeed, filter: {}, skeletonRows: 3 })
			.observations,
		feedbackCards: ALL_FEEDBACK_CARDS,
		group: packagingGroup,
		onOpenGroup: fn(),
		tab: DEFAULT_PRACTICE_TAB,
		onTabChange: fn(),
		skeletonRows: 3,
		loading: false,
		onRetry: fn(),
	},
	argTypes: {
		// A discriminated union renders as a free-text box, which cannot produce a valid value.
		feed: { control: false },
		// The close is the drawer stack's, which the render holds; only the crumbs come from here.
		path: { control: false },
		// A discriminated union, for the reason `feed` gives.
		guidance: { control: false },
		// Drawn from `feed` and the filter, which no control can produce.
		observations: { control: false },
	},
	render: (args) => (
		<StatefulPatch<LevelState>
			initial={{
				stack: [
					{ kind: "practice-group", id: packagingGroup.slug },
					{ kind: "practice", id: args.practice?.slug ?? focusedChanges.slug },
				],
				tab: args.tab,
				filter: args.observationFilter ?? {},
				marked: args.markedFeedbackId,
			}}
		>
			{(state, patch) => (
				<DetailDrawerStack
					stack={state.stack}
					onClose={(depth) => patch({ stack: state.stack.slice(0, depth) })}
				>
					{(entry, level) =>
						entry.kind === "practice" ? (
							<RatedLevel
								{...args}
								nested={level.nested}
								path={{
									behind: args.path.behind,
									onClose: (depth) => patch({ stack: state.stack.slice(0, depth) }),
								}}
								tab={state.tab}
								observationFilter={state.filter}
								onObservationFilterChange={(filter) => patch({ filter })}
								markedFeedbackId={state.marked}
								onFeedbackArrivalShown={() => patch({ marked: undefined })}
								onTabChange={(tab) => {
									args.onTabChange?.(tab);
									patch({ tab });
								}}
								onOpenGroup={() => {
									args.onOpenGroup?.();
									patch({ stack: state.stack.slice(0, 1) });
								}}
							/>
						) : (
							// A covered level is not inert, so it is a dialog with a name like any other.
							<>
								<DetailDrawerHeader nested={level.nested}>
									<DrawerTitle>{packagingGroup.name}</DrawerTitle>
								</DetailDrawerHeader>
								<DrawerBody />
							</>
						)
					}
				</DetailDrawerStack>
			)}
		</StatefulPatch>
	),
	tags: ["autodocs"],
});

const olderSummary = detailReviews[1]?.results[0]?.summary;
if (!hasText(olderSummary)) {
	throw new Error("Expected a second review with a summary in the fixture feed.");
}
const newestSummary = detailResult.summary ?? "";

export const Default = meta.story({
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Feedback/u }));
		// The heading names the practice as its group's table does: the gray pill with the group's
		// icon inside it, only larger.
		const heading = screen.getByRole("heading", { name: focusedChanges.name });
		const pill = heading.querySelector("svg")?.parentElement;
		await expect(pill).not.toBe(heading);
		await expect(getComputedStyle(pill ?? heading).backgroundColor).not.toBe("rgba(0, 0, 0, 0)");
		const [first, second, third] = screen.getAllByRole("tab");
		// The header's trend says in its sentence what a trend compares; no "Trend:" before it.
		const trend = screen.getByRole("button", {
			description:
				/Compares your last .+ reviewed pieces? of work with the .+ before (?:it|them)\.$/u,
		});
		await expect(trend.textContent).not.toMatch(/Trend:/u);
		await expect(screen.queryByText("Standing:")).toBeNull();
		await expect(first).toHaveAccessibleName("Feedback 1");
		await expect(second).toHaveAccessibleName("Observations 3");
		await expect(third).toHaveAccessibleName("Guide");
		// The feedback leads its tab; the introduction and its picture wait in the Guide tab.
		await expect(screen.queryByRole("region", { name: "Introduction" })).not.toBeInTheDocument();
		// No heading repeats the tab's name, and no line under the tabs: the tab names say what each holds.
		await expect(
			within(screen.getByRole("tabpanel", { name: "Feedback 1" })).queryByRole("heading", {
				level: 2,
			}),
		).toBeNull();
		await expect(screen.queryByText(/^Feedback about patterns in your work/u)).toBeNull();
		await expect(screen.getByRole("tab", { name: "Feedback 1" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await expect(screen.getByRole("tab", { name: "Observations 3" })).toHaveAttribute(
			"aria-selected",
			"false",
		);
		await expect(screen.queryByRole("heading", { name: "Observations" })).not.toBeInTheDocument();
	},
});

export const ObservationsTab = meta.story({
	args: {
		tab: "results",
		renderObservation: (result) =>
			result.id === detailResult.id ? observationDetail(detailResult) : undefined,
	},
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Observations/u }));
		await expect(screen.getByRole("tab", { name: "Guide" })).toHaveAttribute(
			"aria-selected",
			"false",
		);
		// Below the top, dismissing returns to the group behind, so the control says Back.
		await expect(screen.getByRole("button", { name: "Back" })).toBeVisible();
		// The tab row has no line under it: the open tab's panel starts with its content.
		await expect(screen.queryByText(/^Observations about your work on this practice/u)).toBeNull();
		await expect(screen.getByRole("tab", { name: "Observations 3" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await expect(screen.getByRole("tab", { name: "Feedback 1" })).toBeVisible();
		await expect(screen.getAllByText(newestSummary)).not.toHaveLength(0);
		await expect(screen.getAllByText(olderSummary)).not.toHaveLength(0);
		// The review also recorded a result on another practice; only this practice's is shown.
		await expect(screen.queryByText(metWithoutSummary.practiceName)).not.toBeInTheDocument();
		await expect(screen.getByRole("heading", { name: focusedChanges.name })).toBeVisible();
		await expect(screen.queryByText(/is evidence only/u)).not.toBeInTheDocument();
	},
});

const completeDetail = (result: ResultList) =>
	result.id === detailResult.id ? observationDetail(detailResult) : undefined;

/**
 * Opened from a review's "Open observation": the link sets the filter to the observation's work and
 * names the observation, which the route also reads on its own.
 */
const selectedArgs = {
	tab: "results",
	renderObservation: completeDetail,
	observationFilter: {
		query: detailResult.item.label,
		observationId: detailResult.id,
		workId: detailResult.item.id,
	},
	selectedObservation: { status: "ready", result: listedResult(detailResult) },
} satisfies Partial<PracticeDetailLevelProps & PracticeObservationsInput>;

/**
 * Opened from a review at one observation: the tab is filtered to that observation's work, the
 * observation is open with its problems and next steps, and no other row is. It is in the history
 * once, with no pinned copy. Going to the Guide tab and back keeps it.
 */
export const SelectedObservation = meta.story({
	args: selectedArgs,
	play: async () => {
		const history = await screen.findByRole("list", { name: "Reviews" });
		await expectSettledVisible(history);
		const observations = screen.getByRole("tabpanel", { name: /^Observations/u });
		await expect(
			within(observations).getByRole("searchbox", { name: "Search observations" }),
		).toHaveValue(detailResult.item.label);
		await expect(within(history).getAllByText(newestSummary)).toHaveLength(1);
		await expect(screen.queryByText(olderSummary)).not.toBeInTheDocument();
		// The asked observation wears the accent's bar; no open row carries an outcome-colored rail.
		await expect(history.querySelectorAll("[data-selected-rail]")).toHaveLength(1);
		await expect(history.querySelector("[data-outcome-rail]")).toBeNull();
		const open = within(history)
			.getAllByRole("button", { expanded: true })
			.filter((button) => button.hasAttribute("aria-controls"));
		await expect(open).toHaveLength(1);
		await expect(
			within(history).getByText("Move the class in one commit and add the cache in the next."),
		).toBeVisible();
		await expect(screen.queryByRole("region", { name: "Introduction" })).not.toBeInTheDocument();
		await expect(precedes(screen.getByRole("tablist", { name: "Practice" }), history)).toBe(true);

		await userEvent.click(screen.getByRole("tab", { name: "Guide" }));
		const guide = await screen.findByRole("tabpanel", { name: "Guide" });
		const intro = within(guide).getByRole("region", { name: "Introduction" });
		await expect(
			within(intro).getByRole("figure", { name: focusedChanges.whatGoodLooksLike ?? "" }),
		).toBeVisible();
		await expect(
			within(guide).getByRole("heading", { level: 3, name: /^Practice guide · \d+ min read$/u }),
		).toBeVisible();

		await userEvent.click(screen.getByRole("tab", { name: /^Observations/u }));
		const back = await screen.findByRole("list", { name: "Reviews" });
		await expect(within(back).getByText(newestSummary)).toBeVisible();
		await expect(screen.queryByRole("region", { name: "Introduction" })).not.toBeInTheDocument();
	},
});

/**
 * The linked observation's review is on a page not loaded yet: the observation joins the history
 * once, in its place by time, read on its own.
 */
export const SelectedObservationNotLoaded = meta.story({
	args: {
		...selectedArgs,
		feed: { ...readyFeed, reviews: detailReviews.slice(1), hasMore: true },
		observationFilter: { observationId: detailResult.id },
	},
	play: async () => {
		const history = await screen.findByRole("list", { name: "Reviews" });
		await expectSettledVisible(history);
		await expect(within(history).getAllByText(newestSummary)).toHaveLength(1);
		await expect(within(history).getByText(olderSummary)).toBeVisible();
		await expect(
			precedes(within(history).getByText(newestSummary), within(history).getByText(olderSummary)),
		).toBe(true);
	},
});

/**
 * The linked observation, read on its own, stands while the rest of the history still loads: the
 * history's placeholder follows it, and it does not wait for the pages.
 */
export const SelectedObservationWhileHistoryLoads = meta.story({
	args: {
		...selectedArgs,
		feed: { status: "loading" },
		observationFilter: { observationId: detailResult.id },
	},
	play: async () => {
		const history = await screen.findByRole("list", { name: "Reviews" });
		await expectSettledVisible(history);
		await expect(within(history).getAllByText(newestSummary)).toHaveLength(1);
		await expect(history.querySelectorAll("li[aria-current=true]")).toHaveLength(1);
	},
});

/** The rest of the history failed: the linked observation still stands, with the error beside it. */
export const SelectedObservationWhenHistoryFailed = meta.story({
	args: {
		...selectedArgs,
		feed: { status: "error", pending: false, error: new Error("offline"), onRetry: fn() },
		observationFilter: { observationId: detailResult.id },
	},
	play: async () => {
		const history = await screen.findByRole("list", { name: "Reviews" });
		await expectSettledVisible(history);
		await expect(within(history).getAllByText(newestSummary)).toHaveLength(1);
		await expectSettledVisible(screen.getByText("We could not load reviews"));
	},
});

/**
 * The linked observation is still on its way and no loaded page holds an observation: the history
 * shows the placeholder only, not a "No observations match" that the observation could still prove
 * wrong.
 */
export const SelectedObservationStillLoading = meta.story({
	args: {
		...selectedArgs,
		feed: { ...readyFeed, reviews: [], hasMore: false },
		observationFilter: { observationId: detailResult.id },
		selectedObservation: { status: "loading" },
	},
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Observations/u }));
		screen.getByText("Loading the observation you opened…");
		await expect(screen.queryByText("No observations match your filters")).not.toBeInTheDocument();
	},
});

/**
 * The observation a card opened could not be read, for instance because its sources are no longer
 * readable: the tab says so and shows nothing of it.
 */
export const SelectedObservationRefused = meta.story({
	args: {
		...selectedArgs,
		feed: { ...readyFeed, reviews: [], hasMore: false },
		observationFilter: { observationId: detailResult.id },
		selectedObservation: { status: "error", error: { status: 404 }, onRetry: fn(), pending: false },
	},
	play: async () => {
		// The own read answers an observation the reader may not read as not found.
		await expectSettledVisible(await screen.findByText("We could not find this observation"));
		await expect(screen.queryByText(newestSummary)).not.toBeInTheDocument();
	},
});

/**
 * The timeframe of Reviews of your work, in the tab row right of Guide: All time by default, so
 * nothing is hidden; a choice is kept with the other filters and read by the server.
 */
export const ObservationsTimeframe = meta.story({
	args: { tab: "results", renderObservation: completeDetail },
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Observations/u }));
		const range = screen.getByRole("radiogroup", { name: "Timeframe" });
		// In the tab row, right of Guide: one setting for the Feedback and the Observations tab.
		await expect(screen.getByRole("tabpanel", { name: /^Observations/u })).not.toContainElement(
			range,
		);
		await expect(screen.getByRole("tablist", { name: "Practice" }).parentElement).toContainElement(
			range,
		);
		await expect(within(range).getByRole("radio", { name: "All time" })).toHaveAttribute(
			"aria-checked",
			"true",
		);
		await expect(
			within(range)
				.getAllByRole("radio")
				.map((radio) => radio.textContent),
		).toStrictEqual(["Last 7 days", "Last 30 days", "Last 90 days", "All time"]);
		await userEvent.click(within(range).getByRole("radio", { name: "Last 30 days" }));
		await expect(within(range).getByRole("radio", { name: "Last 30 days" })).toHaveAttribute(
			"aria-checked",
			"true",
		);
		// The timeframe is not one of the tab's own filters: no Reset appears for it, and no line
		// repeats the count the tab's name carries.
		await expect(screen.queryByRole("button", { name: "Reset" })).not.toBeInTheDocument();
		await expect(screen.queryByText(/match(?:es)? your filters/u)).not.toBeInTheDocument();
		await expect(screen.getByRole("tab", { name: /^Observations \d/u })).toBeVisible();
	},
});

/** A filter on the work: typing "#898" keeps that pull request's observation and opens it. */
export const FilterByWork = meta.story({
	args: { tab: "results", renderObservation: completeDetail },
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Observations/u }));
		const search = await screen.findByRole("searchbox", { name: "Search observations" });
		await userEvent.type(search, "#898");
		const history = screen.getByRole("list", { name: "Reviews" });
		await expect(within(history).getByText(olderSummary)).toBeVisible();
		await expect(within(history).queryByText(newestSummary)).not.toBeInTheDocument();
		// The tab's name carries the count; a screen reader hears it in a status of its own.
		await expect(screen.getByRole("tab", { name: "Observations 1" })).toBeVisible();
		const observationsPanel = screen.getByRole("tabpanel", { name: /^Observations/u });
		await expect(within(observationsPanel).getByRole("status")).toHaveTextContent(
			"1 observation shown.",
		);
		await expect(screen.queryByText(/match(?:es)? your filters/u)).not.toBeInTheDocument();
		// Every observation the search found wears the accent's bar; none claims to be the current one,
		// which only a link's observation is.
		const observations = history.querySelectorAll("ul > li");
		await expect(observations.length).toBeGreaterThan(0);
		await expect(history.querySelectorAll("[data-selected-rail]")).toHaveLength(
			observations.length,
		);
		await expect(history.querySelector("[aria-current]")).toBeNull();
		// The search's own clear button, in the foreground like every control's icon.
		await expect(screen.getByRole("button", { name: "Clear search" })).toBeVisible();
		await userEvent.click(screen.getByRole("button", { name: "Reset" }));
		await expectSettledVisible(await within(history).findByText(newestSummary));
		await expect(screen.getByRole("tab", { name: "Observations 3" })).toBeVisible();
		await expect(history.querySelectorAll("[data-selected-rail]")).toHaveLength(0);
	},
});

/** A filter that keeps nothing says so and offers the way back. */
export const FilterMatchesNothing = meta.story({
	args: {
		tab: "results",
		renderObservation: completeDetail,
		observationFilter: { query: "no such work" },
	},
	play: async () => {
		await expectSettledVisible(await screen.findByText("No observations match your filters"));
		await userEvent.click(screen.getByRole("button", { name: "Clear filters" }));
		await expect(await screen.findByText(newestSummary)).toBeVisible();
	},
});

/**
 * Only the timeframe narrows, and nothing falls in it: no Reset, as the timeframe has its own
 * control, and the way back is a longer timeframe. Reset lets go of the search and keeps the timeframe.
 */
export const TimeframeMatchesNothing = meta.story({
	args: {
		tab: "results",
		renderObservation: completeDetail,
		feed: { ...readyFeed, reviews: [] },
		observationFilter: { since: "7d" },
	},
	play: async () => {
		await expectSettledVisible(await screen.findByText("No observations match your filters"));
		await expect(screen.getByRole("tab", { name: "Observations 0" })).toBeVisible();
		await expect(screen.queryByRole("button", { name: "Reset" })).not.toBeInTheDocument();
		await userEvent.click(screen.getByRole("button", { name: "Show all time" }));
		await expect(
			within(screen.getByRole("radiogroup", { name: "Timeframe" })).getByRole("radio", {
				name: "All time",
			}),
		).toHaveAttribute("aria-checked", "true");
	},
});

/** Reset clears the search and leaves the timeframe as chosen. */
export const ResetKeepsTheTimeframe = meta.story({
	args: {
		tab: "results",
		renderObservation: completeDetail,
		observationFilter: { since: "30d", query: "#898" },
	},
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Observations/u }));
		await userEvent.click(screen.getByRole("button", { name: "Reset" }));
		await expect(screen.getByRole("searchbox", { name: "Search observations" })).toHaveValue("");
		await expect(
			within(screen.getByRole("radiogroup", { name: "Timeframe" })).getByRole("radio", {
				name: "Last 30 days",
			}),
		).toHaveAttribute("aria-checked", "true");
		await expect(screen.queryByRole("radio", { name: "Reset" })).not.toBeInTheDocument();
	},
});

/** A practice with no standing still shows the linked observation, and its words in the Guide tab. */
export const SelectedObservationWithoutStanding = meta.story({
	args: {
		...selectedArgs,
		practice: undefined,
		described: { name: "Pair on schema changes", ...bundledPractice },
	},
	play: async () => {
		await expectSettledVisible(await screen.findByRole("list", { name: "Reviews" }));
		await expect(screen.queryByText("Not reviewed")).toBeNull();
		await expect(screen.queryByRole("region", { name: "Introduction" })).not.toBeInTheDocument();
		await userEvent.click(screen.getByRole("tab", { name: "Guide" }));
		const guide = await screen.findByRole("tabpanel", { name: "Guide" });
		await expect(within(guide).getByText(bundledPractice.whyItMatters)).toBeVisible();
	},
});

export const SelectedObservationPhone = meta.story({
	args: selectedArgs,
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expect(window.innerWidth).toBe(320);
		await expect(window.innerHeight).toBe(568);
		const history = await screen.findByRole("list", { name: "Reviews" });
		await expectSettledVisible(history);
		await expect(screen.queryByRole("region", { name: "Introduction" })).not.toBeInTheDocument();
		await expectNoPanelOverflow(screen.getByRole("dialog", { name: focusedChanges.name }));
	},
});

export const RequestedReviewClean = meta.story({
	args: {
		tab: "results",
		feed: { ...readyFeed, reviews: [requestedCleanReview, ...detailReviews] },
	},
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Observations/u }));
		await expect(screen.getAllByText("Needs attention")).not.toHaveLength(0);
		await expect(
			screen.getByText(/A requested review is evidence only and does not change your standing\./u),
		).toBeVisible();
	},
});

/**
 * Arrived from an observation's "Read it on this practice's Feedback tab": the card its feedback
 * became is scrolled into view and marked with the accent bar, and says it is the current one.
 */
export const FeedbackCardFromAnObservation = meta.story({
	args: {
		tab: "feedback",
		practice: describedPractice,
		markedFeedbackId: [...ALL_FEEDBACK_CARDS]
			.reverse()
			.find((card) => card.practiceSlug === describedPractice.slug)?.feedbackId,
	},
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Feedback/u }));
		const marked = document.querySelector("[data-marked-feedback]");
		await expect(marked).toHaveAttribute("aria-current", "true");
		// Washed once on arrival, not barred for good.
		await expect(marked?.querySelector("[data-arrival-highlight]")).not.toBeNull();
		await expect(marked?.querySelector("[data-selected-rail]")).toBeNull();
		await expect(marked?.querySelector("article")).not.toBeNull();
		await expect(document.querySelectorAll("[data-marked-feedback]")).toHaveLength(
			args.markedFeedbackId === undefined ? 0 : 1,
		);
		// Once per arrival: to Observations and back, the sheen does not play again.
		await userEvent.click(screen.getByRole("tab", { name: /^Observations/u }));
		await userEvent.click(screen.getByRole("tab", { name: /^Feedback/u }));
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Feedback/u }));
		await expect(document.querySelector("[data-arrival-highlight]")).toBeNull();
		await expect(document.querySelector("[data-marked-feedback]")).toBeNull();
	},
});

/** A link may ask for a card the tab no longer lists: it says so instead of marking nothing. */
export const FeedbackCardNoLongerListed = meta.story({
	args: {
		tab: "feedback",
		practice: describedPractice,
		markedFeedbackId: "00000000-0000-4000-8000-00000000f0ff",
	},
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Feedback/u }));
		await expect(
			screen.getByText(/The feedback you came from is no longer listed here/u),
		).toBeVisible();
		await expect(document.querySelector("[data-marked-feedback]")).toBeNull();
	},
});

/** The level's timeframe narrows the Feedback tab's cards too, by the time each card shows. */
export const FeedbackTimeframe = meta.story({
	args: { tab: "feedback", practice: describedPractice, observationFilter: { since: "7d" } },
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Feedback/u }));
		const panel = screen.getByRole("tabpanel", { name: /^Feedback/u });
		const narrowed = within(panel).queryAllByRole("article").length;
		const range = screen.getByRole("radiogroup", { name: "Timeframe" });
		await userEvent.click(within(range).getByRole("radio", { name: "All time" }));
		await expect(within(panel).queryAllByRole("article").length).toBeGreaterThan(narrowed);
	},
});

/** The described practice's cards, every one shown two months ago: older than any short timeframe. */
const describedCardsLongAgo = ALL_FEEDBACK_CARDS.filter(
	(card) => card.practiceSlug === describedPractice.slug,
).map((card) => ({ ...card, timestamp: daysBefore(60) }));

/** The open card is the one the reader can act on now, so no timeframe hides it. */
export const OpenCardOutsideTimeframe = meta.story({
	args: {
		tab: "feedback",
		practice: describedPractice,
		feedbackCards: describedCardsLongAgo,
		observationFilter: { since: "7d" },
	},
	play: async () => {
		const tabpanel = await screen.findByRole("tabpanel", { name: /^Feedback/u });
		await expectSettledVisible(tabpanel);
		const panel = within(tabpanel);
		const open = describedCardsLongAgo.find((card) => isOpenFeedback(card.state));
		if (open === undefined) {
			throw new Error("Expected an open card in the fixture.");
		}
		await expect(panel.getByText("Current feedback")).toBeVisible();
		await expect(panel.getByRole("article", { name: open.headline })).toBeVisible();
		await expect(panel.queryByText("No feedback yet")).toBeNull();
	},
});

/**
 * A timeframe that hides every card says so, as the Observations tab does, instead of "No feedback
 * yet"; Show all time brings the cards back.
 */
export const TimeframeHidesEveryCard = meta.story({
	args: {
		tab: "feedback",
		practice: describedPractice,
		feedbackCards: describedCardsLongAgo.filter((card) => !isOpenFeedback(card.state)),
		observationFilter: { since: "7d" },
	},
	play: async () => {
		const tabpanel = await screen.findByRole("tabpanel", { name: /^Feedback/u });
		await expectSettledVisible(tabpanel);
		const panel = within(tabpanel);
		await expect(panel.getByText("No feedback in this timeframe")).toBeVisible();
		await expect(panel.queryByText("No feedback yet")).toBeNull();
		await expect(panel.queryAllByRole("article")).toHaveLength(0);
		await userEvent.click(panel.getByRole("button", { name: "Show all time" }));
		await waitFor(async () => {
			await expect(panel.queryAllByRole("article").length).toBeGreaterThan(0);
		});
	},
});

const oldestDescribedCard = newestFirst(
	ALL_FEEDBACK_CARDS.filter((card) => card.practiceSlug === describedPractice.slug),
).at(-1);

/**
 * A link to a card older than the level's timeframe: the card shows and is highlighted once, and
 * it stays listed for the rest of the visit after the address lets go of its id; a visit to
 * Observations and back does not replay the highlight.
 */
export const FeedbackCardOutsideTimeframe = meta.story({
	args: {
		tab: "feedback",
		practice: describedPractice,
		observationFilter: { since: "7d" },
		markedFeedbackId: oldestDescribedCard?.feedbackId,
	},
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Feedback/u }));
		const marked = document.querySelector("[data-marked-feedback]");
		await expect(marked).not.toBeNull();
		await expect(marked?.querySelector("[data-arrival-highlight]")).not.toBeNull();
		const title = oldestDescribedCard?.headline ?? "";
		// Once the highlight is over, the card is still listed.
		await waitFor(
			async () => expect(document.querySelector("[data-arrival-highlight]")).toBeNull(),
			{ timeout: 5000 },
		);
		await expect(screen.getByRole("article", { name: title })).toBeVisible();
		await userEvent.click(screen.getByRole("tab", { name: /^Observations/u }));
		await userEvent.click(screen.getByRole("tab", { name: /^Feedback/u }));
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Feedback/u }));
		await expect(screen.getByRole("article", { name: title })).toBeVisible();
		await expect(document.querySelector("[data-arrival-highlight]")).toBeNull();
	},
});

export const FeedbackTab = meta.story({
	args: { tab: "feedback", practice: describedPractice },
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Feedback/u }));
		await expect(screen.getByRole("heading", { level: 3, name: "Current feedback" })).toBeVisible();
		await expect(screen.getByRole("tab", { name: "Feedback 2" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		// The open card stands on its own words; the resolved one keeps the words it was written in.
		const open = screen.getByRole("article", {
			name: "Descriptions name the files, not the problem",
		});
		const resolved = screen.getByRole("article", {
			name: "Descriptions named the what, rarely the why",
		});
		await expect(within(open).getByText("Open")).toBeVisible();
		await expect(
			screen.getByRole("heading", { level: 3, name: "Resolved feedback" }),
		).toBeVisible();
		await expect(within(resolved).getByText("Resolved 9 September")).toBeVisible();
		await userEvent.click(within(open).getByRole("button", { name: "Helpful" }));
		await expect(
			screen.getByRole("textbox", { name: "What worked about this feedback?" }),
		).toBeVisible();
		await expect(
			screen.queryByRole("button", { name: "Learn more about this practice" }),
		).not.toBeInTheDocument();
	},
});

export const FeedbackEmpty = meta.story({
	// A practice no feedback was ever written about, so the tab has nothing to list.
	args: { tab: "feedback", practice: unwrittenAbout },
	play: async () => {
		await expectSettledVisible(await screen.findByText("No feedback yet"));
		await expect(
			screen.getByText(
				"Feedback appears here once a review sees the same pattern in your work more than once. Feedback posted on a single piece of work stays there. Open its observation to find recorded comment links.",
			),
		).toBeVisible();
		await expect(screen.getByRole("tabpanel", { name: /^Feedback/u })).toBeVisible();
		await expect(screen.queryByText("Current feedback")).not.toBeInTheDocument();
		await expect(screen.queryByText("Resolved feedback")).not.toBeInTheDocument();
	},
});

export const FeedbackOnTheWorkOnly = meta.story({
	args: { tab: "feedback", feedbackCards: [] },
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByText("No feedback yet"));
		const tabs = within(screen.getByRole("tablist", { name: "Practice" }));
		const feedback = tabs.getByRole("tab", { name: "Feedback 0" });
		const observations = tabs.getByRole("tab", { name: "Observations 3" });
		feedback.focus();
		await userEvent.keyboard("{ArrowRight}");
		await waitFor(async () => expect(observations).toHaveFocus());
		await expect(args.onTabChange).toHaveBeenLastCalledWith("results");
		const panel = await screen.findByRole("tabpanel", { name: "Observations 3" });
		await expect(within(panel).getAllByText(newestSummary)).not.toHaveLength(0);

		await userEvent.keyboard("{ArrowLeft}");
		await waitFor(async () => expect(feedback).toHaveFocus());
		await expect(args.onTabChange).toHaveBeenLastCalledWith("feedback");
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: "Feedback 0" }));
	},
});

export const GuideTab = meta.story({
	args: { tab: "guide" },
	play: async () => {
		await expectSettledVisible(
			await screen.findByRole("heading", { level: 3, name: /^Practice guide · \d+ min read$/u }),
		);
		await expect(screen.getByRole("tab", { name: "Guide" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		const panel = screen.getByRole("tabpanel", { name: "Guide" });
		for (const heading of [
			"How to do it",
			"When it does not apply",
			"Common mistakes",
			"Sources",
		]) {
			await expect(within(panel).getByRole("heading", { level: 4, name: heading })).toBeVisible();
		}
		await expect(
			within(panel).getByRole("img", { name: /^Three changes follow in order/u }),
		).toBeVisible();
		// The introduction and its picture lead the tab, then the guide.
		const intro = within(panel).getByRole("region", { name: "Introduction" });
		await expect(
			within(intro).getByRole("figure", { name: focusedChanges.whatGoodLooksLike ?? "" }),
		).toBeVisible();
		await expect(
			precedes(
				intro,
				within(panel).getByRole("heading", { level: 3, name: /^Practice guide · \d+ min read$/u }),
			),
		).toBe(true);
		await expect(screen.queryByText("Read more")).not.toBeInTheDocument();
		// A guide does not change over time, so the tab row shows no timeframe here.
		await expect(screen.queryByRole("radiogroup", { name: "Timeframe" })).toBeNull();
	},
});

/** A practice with a picture and no guide still has its Guide tab: the introduction and picture. */
export const WithoutLongGuide = meta.story({
	args: { tab: "guide", guidance: { ...readyGuidance, guide: null } },
	play: async () => {
		const panel = await screen.findByRole("tabpanel", { name: "Guide" });
		await expectSettledVisible(panel);
		await expect(screen.getByRole("tab", { name: "Guide" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		const intro = within(panel).getByRole("region", { name: "Introduction" });
		await expect(within(intro).getByText(focusedChanges.whyItMatters ?? "")).toBeVisible();
		await expect(
			within(intro).getByRole("img", { name: bundledGuidance.visual.alt }),
		).toBeVisible();
		await expect(
			within(panel).queryByRole("heading", { name: /^Practice guide · \d+ min read$/u }),
		).not.toBeInTheDocument();
	},
});

/**
 * A practice with no words, picture or guide has nothing for a Guide tab, so a link that asks for
 * the guide lands on the feedback instead of an empty tab.
 */
export const NothingToExplain = meta.story({
	args: {
		tab: "guide",
		practice: { ...focusedChanges, whyItMatters: null, whatGoodLooksLike: null },
		guidance: { ...readyGuidance, visual: null, guide: null },
	},
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Feedback/u }));
		await expect(screen.getByRole("tab", { name: "Feedback 1" })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await expect(screen.queryByRole("tab", { name: "Guide" })).not.toBeInTheDocument();
		await expect(screen.queryByRole("region", { name: "Introduction" })).not.toBeInTheDocument();
	},
});

/** No "Where you stand" section: the header's badge and trend carry the standing. */
export const WithoutWhereYouStand = meta.story({
	args: { tab: "results" },
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Observations/u }));
		await expect(screen.queryByText("Where you stand")).not.toBeInTheDocument();
		await expect(
			screen.queryByText(/counts most, and older work counts less/u),
		).not.toBeInTheDocument();
	},
});

// Loaded pages cannot establish an exact count until every page is known.
export const MoreToLoad = meta.story({
	args: { tab: "results", feed: { ...readyFeed, hasMore: true } },
	play: async () => {
		await expectSettledVisible(await screen.findByRole("button", { name: "View earlier reviews" }));
		await expect(screen.getByRole("tab", { name: "Observations" })).toBeVisible();
		await expect(screen.queryByRole("tab", { name: /^Observations \d/u })).not.toBeInTheDocument();
		// The feedback cards arrive in one piece, so that tab is counted either way.
		await expect(screen.getByRole("tab", { name: "Feedback 1" })).toBeVisible();
	},
});

/**
 * A practice no review has settled: the header says "No standing yet", as its folded row does, and
 * nothing claims a basis or a direction.
 */
export const NotReviewed = meta.story({
	args: {
		practice: {
			...focusedChanges,
			standing: "NOT_OBSERVED",
			direction: null,
			trendSupport: null,
		},
		feed: { ...readyFeed, reviews: [] },
	},
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Feedback/u }));
		await expect(screen.getAllByRole("button", { name: "No standing yet" })).toHaveLength(1);
		await expect(screen.queryByText("Not reviewed")).toBeNull();
		await expect(screen.queryByText(/No practice in this group/u)).not.toBeInTheDocument();
		await expect(screen.queryByText(/Read from|counts most/u)).not.toBeInTheDocument();
		await expect(screen.queryByText(/pieces? of work$/u)).not.toBeInTheDocument();
		// The trend chip says what a trend needs, in plain words.
		const trend = screen.getByRole("button", { name: /Not enough to compare/u });
		await expect(trend).toHaveAccessibleDescription(
			/^A trend needs more reviewed work\. So far there is too little\./u,
		);
	},
});

/**
 * The rail and the tab it opens on each draw their own shape, so nothing jumps when the level
 * lands: a feedback card by default.
 */
export const Loading = meta.story({
	args: { loading: true, practice: undefined },
	play: async () => {
		await screen.findByText("Loading feedback…");
		await expect(screen.queryByRole("tab")).toBeNull();
	},
});

export const LoadingObservations = meta.story({
	args: { loading: true, practice: undefined, tab: "results" },
	play: async () => {
		await screen.findByText("Loading reviews…");
		await expect(screen.queryByRole("tab")).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: { error: new Error("Unavailable") },
	play: async () => {
		await expectSettledVisible(
			await screen.findByText(`We could not load your standing for ${focusedChanges.name}`),
		);
	},
});

export const GuidanceOnly = meta.story({
	args: {
		practice: undefined,
		described: { name: "Pair on schema changes", ...bundledPractice },
	},
	play: async () => {
		await expectSettledVisible(
			await screen.findByText("This practice offers guidance without automated review."),
		);
		await expect(screen.getByRole("heading", { name: "Pair on schema changes" })).toBeVisible();
		await expect(screen.getByText(bundledPractice.whyItMatters)).toBeVisible();
		await expect(
			screen.getByRole("heading", { level: 3, name: /^Practice guide · \d+ min read$/u }),
		).toBeVisible();
		await expect(screen.queryByRole("tab")).toBeNull();
		await expect(screen.queryByRole("heading", { name: "Observations" })).toBeNull();
		await expect(screen.queryByText("Not reviewed")).toBeNull();
	},
});

/** The server answers 404 for a practice that this workspace does not review, which offers no retry. */
export const Missing = meta.story({
	args: {
		practice: undefined,
		guidance: { status: "error", pending: false, error: { status: 404 }, onRetry: fn() },
	},
	play: async () => {
		await expectSettledVisible(await screen.findByText(/We could not find this practice\./u));
		await expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
	},
});

/** Any other failure says nothing about whether the practice exists, so it offers the retry. */
export const MissingLoadFailed = meta.story({
	args: {
		practice: undefined,
		guidance: { status: "error", pending: false, error: new Error("Unavailable"), onRetry: fn() },
	},
	play: async ({ args }) => {
		await expectSettledVisible(await screen.findByText("We could not load this practice"));
		await expect(screen.queryByText(/We could not find this practice\./u)).toBeNull();
		await userEvent.click(screen.getByRole("button", { name: "Retry" }));
		if (args.guidance.status !== "error") {
			throw new Error("Expected the guidance to have failed.");
		}
		await expect(args.guidance.onRetry).toHaveBeenCalledOnce();
	},
});

export const MobileReflow = meta.story({
	args: { tab: "results" },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Observations/u }));
		// The frontmost panel: the group level behind it is a placeholder with no body to measure.
		const panels = document.querySelectorAll<HTMLElement>('[data-slot="drawer-content"]');
		const frontmost = [...panels].at(-1);
		if (!frontmost) {
			throw new Error("Expected the practice level to be open.");
		}
		await expectNoPanelOverflow(frontmost);
	},
});

// --- The pattern label and the folds ------------------------------------------------------------

/** The pattern stays in the group's table, never in this header. */
export const PatternNotInHeader = meta.story({
	args: { practice: describedPractice },
	play: async () => {
		await expectSettledVisible(
			await screen.findByRole("heading", { name: describedPractice.name }),
		);
		await expect(screen.queryByText(/^Has open feedback/u)).not.toBeInTheDocument();
	},
});

/**
 * A practice that never applied has no standing yet, as its folded row says; why stays behind the
 * badge, so it reads as no gap.
 */
export const NeverApplied = meta.story({
	args: {
		practice: { ...focusedChanges, standing: "NO_OPPORTUNITY", doesNotApplyOnly: true },
		neverApplied: true,
	},
	play: async () => {
		const badge = await screen.findByRole("button", { name: "No standing yet" });
		await expect(badge).toHaveAccessibleDescription(/did not apply to your work/u);
		await expect(screen.queryByText("Does not apply to your work yet")).toBeNull();
	},
});

/**
 * The standing includes earlier observations whose criterion version is unavailable. The level marks
 * that basis beside the badge; those observations provide no trend or quoted feedback.
 */
export const EarlierReviewsCriteriaUnknown = meta.story({
	args: {
		practice: {
			...focusedChanges,
			standing: "MIXED",
			basis: "EARLIER_REVIEWS_CRITERIA_UNKNOWN",
			direction: null,
			trendSupport: null,
			toWorkOn: [],
			strengths: [],
		},
	},
	play: async () => {
		await expectSettledVisible(
			await screen.findByText("Based on earlier reviews, the criteria might have changed"),
		);
		await expect(screen.queryByRole("button", { name: /^Based on earlier reviews/u })).toBeNull();
	},
});

/** A practice its current reviews decided carries no earlier-reviews mark. */
export const CurrentReviewsCarryNoMark = meta.story({
	args: { practice: { ...focusedChanges, basis: "CURRENT_REVIEWS" } },
	play: async () => {
		await screen.findAllByRole("heading");
		await expect(screen.queryByText(/^Based on earlier reviews/u)).toBeNull();
	},
});

export const NeverAppliedDark = meta.story({
	args: { practice: describedPractice, neverApplied: true },
	globals: { theme: "dark" },
});

export const NeverAppliedPhone = meta.story({
	args: { practice: describedPractice, neverApplied: true },
	globals: { viewport: { value: "mobile" } },
});

export const ObservationLoading = meta.story({
	args: {
		tab: "results",
		renderObservation: () => (
			<div aria-busy="true" className="flex flex-col gap-3">
				<span className="sr-only">Loading observation…</span>
				<Skeleton className="h-5 w-3/4" />
				<Skeleton className="h-16 w-full" />
			</div>
		),
	},
});

export const ObservationError = meta.story({
	args: {
		tab: "results",
		renderObservation: () => (
			<QueryErrorAlert
				error={{ status: 503 }}
				title="We could not load this observation"
				pending={false}
				onRetry={fn()}
			/>
		),
	},
	play: async () => {
		await expectSettledVisible(await screen.findByRole("tabpanel", { name: /^Observations/u }));
		await expect(screen.getByText("We could not load this observation")).toBeVisible();
		await expect(screen.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});

export const CompleteObservationPhone = meta.story({
	...ObservationsTab.input,
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expect(window.innerWidth).toBe(320);
		const heading = await screen.findByRole("tabpanel", { name: /^Observations/u });
		await expectSettledVisible(heading);
		await expect(
			screen.getByText("Move the class in one commit and add the cache in the next."),
		).toBeVisible();
		await expect(
			screen.getByText("Say in the description that the loader now caches per workspace."),
		).toBeVisible();
		const panel = heading.closest<HTMLElement>('[data-slot="drawer-content"]');
		if (panel === null) {
			throw new Error("The observation belongs to a drawer");
		}
		await expectNoPanelOverflow(panel);
	},
});

const feedbackScroll = recordScrollIntoView();

async function expectFeedbackArrival(behavior: ScrollBehavior) {
	const panel = await screen.findByRole("tabpanel", { name: /^Feedback/u });
	const card = within(panel).getByRole("article", { name: oldestDescribedCard?.headline });
	const target = card.closest<HTMLElement>("[data-marked-feedback]");
	const viewport = card.closest<HTMLElement>('[data-slot="drawer-body"]');
	if (target === null || viewport === null) {
		throw new Error("The linked feedback must be marked inside the practice drawer");
	}

	await expect(feedbackScroll.behaviorsFor(target)).toEqual([behavior]);
	await waitFor(async () => {
		const view = viewport.getBoundingClientRect();
		const box = card.getBoundingClientRect();
		await expect(viewport.scrollTop).toBeGreaterThan(0);
		await expect(box.top + box.height / 2).toBeGreaterThanOrEqual(view.top);
		await expect(box.top + box.height / 2).toBeLessThanOrEqual(view.bottom);
	});
}

export const MarkedFeedbackGlides = meta.story({
	args: {
		tab: "feedback",
		practice: describedPractice,
		markedFeedbackId: oldestDescribedCard?.feedbackId,
	},
	beforeEach: feedbackScroll.beforeEach(false),
	play: async () => {
		await expectFeedbackArrival("smooth");
	},
});

export const MarkedFeedbackUnderReducedMotion = meta.story({
	...MarkedFeedbackGlides.input,
	beforeEach: feedbackScroll.beforeEach(true),
	play: async () => {
		// The root scroll-behavior e2e test proves that auto jumps under reduced motion.
		await expectFeedbackArrival("auto");
	},
});
