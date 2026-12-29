import { Link } from "@tanstack/react-router";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { documentAttempts, reviewedWork } from "@/stories/reviewed-work";
import { ReviewAttempts, WorkReviewList } from "./WorkReviewList";

import { buttonVariants } from "@/components/ui/button";
import {
	ada,
	GITLAB_OPEN_WORK,
	GITLAB_WORK_LOG,
	NOTHING_OPEN,
	OPEN_WORK,
	OVERVIEW,
	QUIET_OVERVIEW,
	readyOverview,
	WORK_LOG,
	YEAR_OVERVIEW,
} from "@/stories/activity-story-data";
import { withProvider, withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";

import { periodLabel } from "./activity-period";
import { ActivityPage } from "./ActivityPage";
import type { CopyWorkActionProps } from "./CopyWorkAction";

const onRetry = fn();
const copy: CopyWorkActionProps = {
	open: false,
	onOpenChange: fn(),
	state: { status: "loading" },
	onCopy: fn(),
};

const readyTimeline = (items = WORK_LOG) => ({
	status: "ready" as const,
	stale: false,
	items,
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: fn(),
	copy,
});

/** The standard workspace page width (`PageLayout`), shared with Workspace activity. */
const STANDARD_PAGE_WIDTH = "1152px";

function pageMaxWidth(heading: HTMLElement): string | undefined {
	const page = heading.closest<HTMLElement>(".mx-auto");
	return page === null ? undefined : getComputedStyle(page).maxWidth;
}

const meta = preview.meta({
	component: ActivityPage,
	parameters: { layout: "fullscreen", chromatic: { viewports: [320, 1440] } },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		providerType: "GITHUB",
		account: { status: "ready", login: ada.login },
		period: { kind: "preset", preset: "90d" },
		onPeriodChange: fn(),
		openWork: { status: "ready", openWork: OPEN_WORK, login: ada.login },
		overview: readyOverview(OVERVIEW),
		timeline: readyTimeline(),
		week: { onChange: fn() },
	},
	argTypes: { account: { control: false } },
});

export const SelectWeek = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const buttons = within(
			await canvas.findByRole("group", { name: "Code reviews by week" }),
		).getAllByRole("button");
		for (const button of buttons.slice(0, 1)) {
			await userEvent.click(button);
		}
		await expect(args.week.onChange).toHaveBeenCalledWith(
			expect.stringMatching(/^\d{4}-\d{2}-\d{2}$/u),
		);
		await userEvent.click(canvas.getByText("Show weekly counts as a table"));
		await expect(canvas.getByRole("table", { name: "Weekly work counts" })).toBeVisible();
	},
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		// The standard workspace width, as on the Workspace tab; loading and error states use it too.
		await expect(pageMaxWidth(canvas.getByRole("heading", { level: 1, name: "Work: Yours" }))).toBe(
			STANDARD_PAGE_WIDTH,
		);
		// Action before history: what needs you, what is assigned, then the period, then the timeline.
		const headings = canvas
			.getAllByRole("heading", { level: 2 })
			.map((heading) => heading.textContent);
		await expect(headings).toStrictEqual([
			"Needs your attention",
			"Approved",
			"Last 90 days",
			"Repositories",
			"Timeline",
		]);
		await userEvent.click(canvas.getByRole("radio", { name: "All time" }));
		await expect(args.onPeriodChange).toHaveBeenCalledWith({ kind: "preset", preset: "all" });
		await userEvent.click(canvas.getByRole("button", { name: "Copy as text" }));
		await expect(copy.onOpenChange).toHaveBeenCalledWith(true, expect.anything());
	},
});

/**
 * While another range loads, the previous range's figures stand in, drained of colour and marked
 * busy — and, after a moment, the range control says so in words too.
 */
export const FilteredOpenWork = meta.story({
	args: {
		historyExcluded: true,
		repositoryFilter: {
			options: ["orbit-labs/dashboard", "orbit-labs/telemetry-service"],
			selected: ["orbit-labs/dashboard"],
			onChange: fn(),
		},
	},
});

export const Updating = meta.story({
	args: { overview: { status: "ready", overview: OVERVIEW, stale: true } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Updating…", undefined, { timeout: 3000 })).toBeVisible();
		await expect(canvas.getByRole("status")).toHaveTextContent("Updating…");
	},
});

/** A first week: nothing open, nothing done, every region saying so in a line. */
export const FirstWeek = meta.story({
	args: {
		openWork: { status: "ready", openWork: NOTHING_OPEN, login: ada.login },
		overview: readyOverview(QUIET_OVERVIEW),
		timeline: readyTimeline([]),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Nothing needs your attention")).toBeVisible();
		await expect(canvas.getByText("No project activity in this range")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Copy as text" })).not.toBeInTheDocument();
	},
});

export const TwelveMonths = meta.story({
	args: {
		period: { kind: "preset", preset: "1y" },
		overview: readyOverview(YEAR_OVERVIEW, "1y"),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2, name: "Last 12 months" })).toBeVisible();
	},
});

/** A custom range names its days, and no preset is pressed. */
export const CustomRange = meta.story({
	args: {
		period: { kind: "custom", from: daysBefore(60), to: daysBefore(31) },
	},
	play: async ({ args, canvas }) => {
		await expect(
			canvas.getByRole("button", { name: `${periodLabel(args.period)}, custom range` }),
		).toBeVisible();
		await expect(canvas.getByRole("radio", { name: "30 days" })).toHaveAttribute(
			"aria-checked",
			"false",
		);
	},
});

export const GitLab = meta.story({
	decorators: [withProvider("GITLAB")],
	args: {
		providerType: "GITLAB",
		openWork: { status: "ready", openWork: GITLAB_OPEN_WORK, login: ada.login },
		timeline: readyTimeline(GITLAB_WORK_LOG),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /^Merge requests/u })).toBeVisible();
	},
});

export const Dark = meta.story({ globals: { theme: "dark" } });

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

/** Until the membership says whose activity this is, every region holds its shape. */
export const Loading = meta.story({
	args: {
		account: { status: "loading" },
		openWork: { status: "loading" },
		overview: { status: "loading" },
		timeline: { status: "loading" },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Work: Yours" })).toBeVisible();
		await expect(canvas.queryAllByRole("link")).toHaveLength(0);
		await expect(pageMaxWidth(canvas.getByRole("heading", { level: 1, name: "Work: Yours" }))).toBe(
			STANDARD_PAGE_WIDTH,
		);
	},
});

/** Each read of the page fails on its own, and says which part is missing. */
export const ReadsFailed = meta.story({
	args: {
		openWork: { status: "error", error: new Error("Network down"), pending: false, onRetry: fn() },
		overview: { status: "error", error: new Error("Network down"), pending: false, onRetry: fn() },
		timeline: { status: "error", error: new Error("Network down"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t load open work")).toBeVisible();
		await expect(canvas.getByText("Couldn’t load the summary")).toBeVisible();
		await expect(canvas.getByText("Couldn’t load activity")).toBeVisible();
		// A failed read is no claim that there is nothing.
		await expect(canvas.queryByText("Nothing needs your attention")).not.toBeInTheDocument();
		await expect(canvas.queryByText("No project activity in this range")).not.toBeInTheDocument();
	},
});

export const MembershipFailed = meta.story({
	args: { account: { pending: false, status: "error", error: new Error("Network down"), onRetry } },
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.queryByRole("heading", { name: "Needs your attention" }),
		).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(onRetry).toHaveBeenCalledOnce();
		// The same width as the loaded page, so a retry does not make the page jump.
		await expect(pageMaxWidth(canvas.getByRole("heading", { level: 1, name: "Work: Yours" }))).toBe(
			STANDARD_PAGE_WIDTH,
		);
	},
});

export const NoConnectedAccount = meta.story({
	args: {
		account: {
			status: "none",
			settingsLink: (
				<Link
					to="/settings"
					hash="connected-accounts"
					className={buttonVariants({ variant: "outline" })}
				>
					Connect an account
				</Link>
			),
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 2, name: "No connected account" }),
		).toBeVisible();
		await expect(
			canvas.queryByRole("heading", { name: "Needs your attention" }),
		).not.toBeInTheDocument();
	},
});

export const WithoutSourceControl = meta.story({
	args: {
		providerType: "UNKNOWN",
		account: { status: "none", settingsLink: <a href="/settings">Connect an account</a> },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No activity to show")).toBeVisible();
		await expect(canvas.queryByText(/Connect/u)).not.toBeInTheDocument();
	},
});

export const WithReviews = meta.story({
	args: {
		reviews: (
			<WorkReviewList
				state={{ status: "ready", reviews: reviewedWork }}
				history={() => (
					<ReviewAttempts
						state={{ status: "ready", reviews: documentAttempts }}
						reviewLink={(row) => <a href={`#review-${row.reviewId}`} />}
					/>
				)}
				reviewLink={(row) => (
					<a href={`/w/orbit/my-reviews?review=${row.reviewId}/${row.itemId}`} />
				)}
				feedbackLink={(row) => <a href={`/w/orbit/feedback/${row.itemId}`} />}
				allReviews={<a href="/w/orbit/my-reviews">All reviews</a>}
			/>
		),
	},
});
