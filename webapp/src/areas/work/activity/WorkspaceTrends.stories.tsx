import { expect, fn, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { ActivityAction } from "@/api/types.gen";
import { PEOPLE, peopleOf, readyPeople } from "@/stories/activity-story-data";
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

async function expectStateBars(figure: HTMLElement, count = 2) {
	await expect(figure.querySelectorAll("[data-slot=chart]")).toHaveLength(count);
	const rows = within(figure).getAllByRole("listitem").slice(0, count);
	await waitFor(async () => {
		const colors = rows.map((row) => {
			const icon = row.querySelector("p svg");
			const bar = row.querySelector(".recharts-bar-rectangle path");
			if (!icon || !bar) {
				throw new Error("Missing activity icon or bar");
			}
			return { icon: getComputedStyle(icon).color, bar: getComputedStyle(bar).fill };
		});
		for (const { icon, bar } of colors) {
			await expect(bar).toBe(icon);
		}
		await expect(colors[0]?.icon).not.toBe(colors[1]?.icon);
	});
}

export const Default = meta.story({
	decorators: [
		(Story) => (
			<ActivityProvider value="GITHUB">
				<Story />
			</ActivityProvider>
		),
	],
	play: async ({ canvas, userEvent }) => {
		await expectStateBars(canvas.getByRole("figure"));
		await userEvent.click(canvas.getByRole("tab", { name: "Reviews" }));
		await expect(canvas.getByRole("figure")).toHaveAccessibleName("3 reviews issued");
		await expect(canvas.getByText("Average per day").nextElementSibling).toHaveTextContent("1.0");
		await userEvent.click(canvas.getByRole("button", { name: "Show as table" }));
		const daily = canvas.getByRole("table", { name: "Reviews by day" });
		await expect(within(daily).getAllByRole("row")).toHaveLength(4);
		await expect(within(daily).getByRole("columnheader", { name: "Reviews issued" })).toBeVisible();
		await userEvent.click(canvas.getByRole("radio", { name: "Week" }));
		await expect(
			within(canvas.getByRole("table", { name: "Reviews by week" })).getAllByRole("row"),
		).toHaveLength(3);
		await expect(canvas.queryByRole("link")).not.toBeInTheDocument();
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
		const figures = canvas.getAllByRole("figure");
		await expect(figures).toHaveLength(2);
		for (const figure of figures) {
			await expectStateBars(figure, 3);
		}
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
		await expectStateBars(canvas.getByRole("figure"));
		await expect(canvas.getByText("Merge requests merged")).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Comments" }));
		await expect(canvas.getByRole("figure")).toHaveAccessibleName("7 comments");
		await userEvent.click(canvas.getByRole("button", { name: "Show as table" }));
		await expect(canvas.getByRole("row", { name: /3 4 7$/u })).toBeVisible();
		await expectNoPageOverflow();
	},
});
const empty = { ...activity, actionSeries: { days: [], weeks: [] } };
export const Empty = meta.story({
	args: { people: readyPeople(empty) },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("None in this range")).toBeVisible();
		await expect(canvasElement.querySelectorAll("[data-slot=chart]")).toHaveLength(0);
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
		await userEvent.click(canvas.getByRole("tab", { name: "Reviews" }));
		await expect(canvas.getByRole("figure")).toHaveAccessibleName("3 reviews issued");
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(retryRefresh).toHaveBeenCalledOnce();
	},
});
