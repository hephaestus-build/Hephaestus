import { expect, fn, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { ActivityAction } from "@/api/types.gen";
import { PEOPLE, peopleOf, readyPeople } from "@/stories/activity-story-data";
import { drawnCharts, trendBlocks } from "@/stories/charts";
import { withStandardPage } from "@/stories/decorators";
import { merge, pull } from "@/stories/integrations/examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ActivityProvider } from "./activity-grammar";
import { ActivityGroups } from "./ActivityGroups";
import { WorkspaceTrends } from "./WorkspaceTrends";

const from = new Date("2026-03-08T12:00Z");
const to = new Date("2026-03-11T00:00Z");
const actions: ActivityAction[] = [
	{ kind: "PULL_REQUEST_OPENED", count: 2 },
	{ kind: "PULL_REQUEST_MERGED", count: 1 },
	{ kind: "REVIEW_APPROVED", count: 2 },
	{ kind: "REVIEW_COMMENTED", count: 1 },
	{ kind: "COMMENTED", count: 3 },
	{ kind: "CODE_COMMENTED", count: 4 },
];
const activity = {
	...peopleOf([]),
	from,
	to,
	actionSeries: {
		days: [{ start: new Date("2026-03-10T00:00Z"), actions }],
		weeks: [{ start: new Date("2026-03-09T00:00Z"), actions }],
	},
};
const meta = preview.meta({
	component: WorkspaceTrends,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		people: readyPeople(activity),
		period: { kind: "custom", from, to: new Date("2026-03-10T00:00Z") },
	},
});

/** Each kind has a lane, and a kind's bars take the colour of its icon. */
async function expectStateBars(figure: HTMLElement, lanes: number) {
	await expect(await drawnCharts(figure)).toHaveLength(lanes);
	await waitFor(async () => {
		const colors = within(figure)
			.getAllByRole("listitem")
			.flatMap((row) => {
				const icon = row.querySelector("p svg");
				const bar = row.querySelector(".recharts-bar-rectangle path");
				return icon && bar
					? [{ icon: getComputedStyle(icon).color, bar: getComputedStyle(bar).fill }]
					: [];
			});
		await expect(colors.length).toBeGreaterThan(1);
		for (const { icon, bar } of colors) {
			await expect(bar).toBe(icon);
		}
		await expect(colors[0]?.icon).not.toBe(colors[1]?.icon);
	});
}

/** Every category shows at once. The table under the chart holds every series. */
export const Default = meta.story({
	decorators: [
		(Story) => (
			<ActivityProvider value="GITHUB">
				<Story />
			</ActivityProvider>
		),
	],
	play: async ({ canvas, canvasElement, userEvent }) => {
		await expect(trendBlocks(canvasElement)).toEqual([
			"Pull requests",
			"Reviews",
			"Comments",
			"Issues",
		]);
		await expectStateBars(canvas.getByRole("figure", { name: "1 pull request merged" }), 3);
		const reviews = canvas.getByRole("figure", { name: "3 reviews issued" });
		await expect(within(reviews).getByText("Average per day").nextElementSibling).toHaveTextContent(
			"1.0",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Show as table" }));
		const daily = canvas.getByRole("table", { name: "Activity by day" });
		await expect(within(daily).getAllByRole("row")).toHaveLength(5);
		await expect(within(daily).getByRole("columnheader", { name: "Reviews issued" })).toBeVisible();
		await userEvent.click(canvas.getByRole("radio", { name: "Week" }));
		await expect(
			within(canvas.getByRole("table", { name: "Activity by week" })).getAllByRole("row"),
		).toHaveLength(4);
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
	},
});

/**
 * A page that counts the requests elsewhere leaves their block out, in the chart and in the table.
 */
export const WithoutRequests = meta.story({
	args: { hideRequests: true },
	decorators: Default.input.decorators,
	play: async ({ canvas, canvasElement, userEvent }) => {
		await expect(trendBlocks(canvasElement)).toEqual(["Reviews", "Comments", "Issues"]);
		await expect(canvas.queryByRole("figure", { name: /pull request/u })).toBeNull();
		await expect(canvas.getByRole("figure", { name: "3 reviews issued" })).toBeVisible();
		await expect(canvas.getByRole("figure", { name: "7 comments" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Show as table" }));
		const daily = within(canvas.getByRole("table", { name: "Activity by day" }));
		await expect(daily.queryByRole("columnheader", { name: "Pull requests" })).toBeNull();
		await expect(daily.getByRole("columnheader", { name: "Reviews" })).toBeVisible();
	},
});

/** Only requests in the period: the other blocks stand at zero, and the trend does not say that nothing happened. */
export const WithoutRequestsOnlyRequests = meta.story({
	args: {
		hideRequests: true,
		people: readyPeople({
			...activity,
			actionSeries: {
				days: [{ start: new Date("2026-03-10T00:00Z"), actions: actions.slice(0, 2) }],
				weeks: [{ start: new Date("2026-03-09T00:00Z"), actions: actions.slice(0, 2) }],
			},
		}),
	},
	decorators: Default.input.decorators,
	play: async ({ canvas, canvasElement }) => {
		await expect(trendBlocks(canvasElement)).toEqual(["Reviews", "Comments", "Issues"]);
		await expect(canvas.getByRole("figure", { name: "0 reviews issued" })).toBeVisible();
		await expect(canvas.queryByText("No activity in this period")).toBeNull();
	},
});
export const ByTool = meta.story({
	args: {
		people: readyPeople(peopleOf(PEOPLE)),
		period: { kind: "preset", preset: "90d" },
	},
	render: (args) => (
		<ActivityGroups
			state={{
				status: "ready",
				groups: [
					{ source: pull, people: args.people },
					{ source: merge, people: readyPeople(peopleOf(PEOPLE.slice(0, 2))) },
				],
			}}
		>
			{(group) => <WorkspaceTrends people={group.people} period={args.period} />}
		</ActivityGroups>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("figure")).toHaveLength(8);
		await expectStateBars(canvas.getByRole("figure", { name: /pull requests merged/u }), 3);
		await expectStateBars(canvas.getByRole("figure", { name: /merge requests merged/u }), 3);
		await expect(canvas.getByText("Pull requests merged")).toBeVisible();
		await expect(canvas.getByText("Merge requests merged")).toBeVisible();
	},
});

export const GitLabDark = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	decorators: [
		(Story) => (
			<ActivityProvider value="GITLAB">
				<Story />
			</ActivityProvider>
		),
	],
	play: async ({ canvas, userEvent }) => {
		await expectStateBars(canvas.getByRole("figure", { name: "1 merge request merged" }), 3);
		await expect(canvas.getByText("Merge requests merged")).toBeVisible();
		await expect(canvas.getByRole("figure", { name: "7 comments" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Show as table" }));
		await expect(canvas.getByRole("row", { name: /3 4 7 0 0$/u })).toBeVisible();
		await expectNoPageOverflow();
	},
});
const empty = { ...activity, actionSeries: { days: [], weeks: [] } };
export const Empty = meta.story({
	args: { people: readyPeople(empty) },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("No activity in this period")).toBeVisible();
		await expect(canvasElement.querySelectorAll("[data-slot=plot]")).toHaveLength(0);
	},
});
export const Loading = meta.story({ args: { people: { status: "loading" } } });
export const Updating = meta.story({
	args: { people: { status: "ready", people: activity, stale: true } },
});
const onRetry = fn();
export const Failed = meta.story({
	args: { people: { status: "error", error: new Error("Network down"), pending: false, onRetry } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

const retryRefresh = fn();
export const RefreshFailed = meta.story({
	args: {
		people: {
			status: "ready",
			people: activity,
			stale: false,
			refreshFailure: { error: new Error("Network down"), pending: false, onRetry: retryRefresh },
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not refresh trends")).toBeVisible();
		await expect(canvas.getByRole("figure", { name: "3 reviews issued" })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(retryRefresh).toHaveBeenCalledOnce();
	},
});
