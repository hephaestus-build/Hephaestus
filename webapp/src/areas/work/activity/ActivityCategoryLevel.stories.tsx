import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import { DetailDrawerStack } from "@/components/patterns/details/drawer/DetailDrawerStack";
import { ada, readyOverview, OVERVIEW, WORK_LOG } from "@/stories/activity-story-data";
import { withPageBehind } from "@/stories/decorators";
import { HeldCopy } from "@/stories/held-copy";
import { settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { categoryChartStateOf } from "./activity-category-chart";
import { loadActivityLists } from "./activity-lists";
import { categoryLevel } from "./activity-search";
import { ActivityCategoryLevel } from "./ActivityCategoryLevel";
import type { CopyWorkActionProps } from "./CopyWorkAction";

const copy: CopyWorkActionProps = {
	open: false,
	onOpenChange: fn(),
	state: { status: "loading" },
	onCopy: fn(),
};

const onRetryChart = fn();
const onRetryTimeline = fn();

const reviews = WORK_LOG.flatMap((item) => {
	const actions = item.actions.filter((action) => action.kind.startsWith("REVIEW_"));
	return actions.length > 0 ? [{ ...item, actions }] : [];
});

// The level has no page of its own, so every story mounts a real drawer over a real page.
const meta = preview.meta({
	// The plays read a list at once. The stories of `LazyActivityLists` show the wait for its code.
	loaders: [loadActivityLists],
	component: ActivityCategoryLevel,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	args: {
		path: { behind: [{ label: "Work", depth: 0 }], onClose: fn() },
		category: "reviews",
		period: { kind: "preset", preset: "30d" },
		person: ada,
		chart: categoryChartStateOf(readyOverview(OVERVIEW), "reviews"),
		workLog: {
			status: "ready",
			stale: false,
			items: reviews,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore: fn(),
			copy,
		},
		subject: { people: "one", userId: ada.id },
	},
	argTypes: { path: { control: false } },
	render: (args) => (
		<Stateful initial={[categoryLevel("reviews")]}>
			{(stack, setStack) => (
				<DetailDrawerStack stack={stack} onClose={(depth) => setStack(stack.slice(0, depth))}>
					{(_entry, level) => (
						<HeldCopy copy={copy}>
							{(held) => (
								<ActivityCategoryLevel
									{...args}
									workLog={
										args.workLog.status === "ready" && args.workLog.copy
											? { ...args.workLog, copy: held }
											: args.workLog
									}
									nested={level.nested}
									path={{
										behind: args.path.behind,
										onClose: (depth) => setStack(stack.slice(0, depth)),
									}}
								/>
							)}
						</HeldCopy>
					)}
				</DetailDrawerStack>
			)}
		</Stateful>
	),
	tags: ["drawer-level"],
});

export const Default = meta.story({
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { level: 2, name: "Reviews" })).toBeVisible();
		await expect(panel.getByText(/^Last 30 days/u)).toBeVisible();
		await expect(panel.getByRole("link", { name: /^Ada Lovelace/u })).toBeVisible();
		await expect(panel.getByRole("figure")).toHaveAccessibleName(/reviewed\. Busiest week/u);
		await userEvent.click(panel.getByRole("button", { name: "Copy as text" }));
		await expect(copy.onOpenChange).toHaveBeenCalledWith(true);
		await expect(await screen.findByRole("dialog", { name: "Copy as text" })).toBeVisible();
	},
});

export const Empty = meta.story({
	args: {
		workLog: {
			status: "ready",
			stale: false,
			items: [],
			hasMore: false,
			isLoadingMore: false,
			onLoadMore: fn(),
			copy,
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("No activity in this period")).toBeVisible();
		await expect(panel.queryByRole("button", { name: "Copy as text" })).not.toBeInTheDocument();
	},
});

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPanelOverflow(await settledDrawerPanel());
	},
});

export const Loading = meta.story({
	args: { chart: { status: "loading" }, workLog: { status: "loading" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.queryByRole("figure")).not.toBeInTheDocument();
		await expect(panel.queryByRole("button", { name: "Copy as text" })).not.toBeInTheDocument();
	},
});

/** The chart and the timeline are two reads: each names its own failure and has its own Retry. */
export const Failed = meta.story({
	args: {
		chart: {
			status: "error",
			error: new Error("Network down"),
			pending: false,
			onRetry: onRetryChart,
		},
		workLog: {
			status: "error",
			error: new Error("Network down"),
			pending: false,
			onRetry: onRetryTimeline,
		},
	},
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("We could not load the chart")).toBeVisible();
		await expect(panel.getByText("We could not load activity")).toBeVisible();
		await expect(panel.queryByText("No activity in this period")).not.toBeInTheDocument();
		const retries = panel.getAllByRole("button", { name: "Retry" });
		await expect(retries).toHaveLength(2);
		for (const retry of retries) {
			await userEvent.click(retry);
		}
		await expect(onRetryChart).toHaveBeenCalledOnce();
		await expect(onRetryTimeline).toHaveBeenCalledOnce();
	},
});

/** Nobody by the owner's login contributed in the period, so there is no chart and no timeline. */
export const Absent = meta.story({
	args: { absent: true },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("No activity in this period")).toBeVisible();
		await expect(panel.queryByRole("figure")).not.toBeInTheDocument();
		await expect(panel.queryByRole("heading", { name: "Timeline" })).not.toBeInTheDocument();
	},
});
