import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { filterText, type WorkQuery } from "@/areas/work/work-address";
import { InlineLink } from "@/components/ui/inline-link";
import { LevelBody } from "@/integrations/levels/LevelBody";
import { workType } from "@/integrations/registry";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { minutesBefore } from "@/stories/story-clock";
import { overviewWorld, worldOverview } from "@/stories/world-overview";

import { type ChartDetailTarget, chartDetailOf } from "./chart-detail";
import { ChartDetail } from "./ChartDetail";

const opened = fn();
const link = (target: string) => (
	<InlineLink
		tone="inherit"
		onClick={() => {
			opened(target);
		}}
	/>
);

const OVERVIEW = worldOverview(overviewWorld());
const NO_CODE = new Set(["SLACK", "OUTLINE"]);

const typeKey = (provider: string, kind: string) => workType(provider, kind)?.key;

function ready(chart: ChartDetailTarget["chart"], query: WorkQuery = {}, overview = OVERVIEW) {
	const detail = chartDetailOf(overview, { chart, query }, typeKey);
	if (detail === undefined) {
		throw new Error(`The story world has no detail of ${chart}`);
	}
	// No read of the story world says when a tool was last updated, so the stories say it for one.
	const sources = detail.sources?.map((source) =>
		source.provider === "SLACK" ? { ...source, updatedAt: minutesBefore(12) } : source,
	);
	return { status: "ready" as const, detail: { ...detail, sources } };
}

const slot = (text: string) => (
	<p className="rounded-lg border border-dashed p-4 text-sm text-muted-foreground">{text}</p>
);

/**
 * The body of the level that a chart of the overview opens in the drawer, in the width of the
 * drawer. A card and one mark of a card open the same body: only the data differs. Every part is
 * there only when it has data. The header of the level and the list of the work are the host's.
 */
const meta = preview.meta({
	component: ChartDetail,
	parameters: { layout: "fullscreen" },
	decorators: [
		(Story) => (
			<div className="mx-auto w-full max-w-2xl [--drawer-inset:--spacing(6)]">
				<LevelBody>
					<Story />
				</LevelBody>
			</div>
		),
	],
	render: (args) => (
		<Stateful initial={args.period}>
			{(period, setPeriod) => (
				<ChartDetail
					{...args}
					period={period}
					onPeriodChange={(next) => {
						setPeriod(next);
						args.onPeriodChange?.(next);
					}}
				/>
			)}
		</Stateful>
	),
	args: {
		state: ready("measures"),
		period: "month",
		onPeriodChange: fn(),
		markLink: (patch) => link(`mark:${filterText(patch)}`),
		itemLink: (id) => link(`item:${id}`),
		items: slot("The work behind the chart, as the host lists it"),
	},
});

/**
 * The card "Activity": one chart per type under its tool, each with its count and, where it
 * differs, the count of the period before. A type opens the same body for that type alone.
 */
export const Activity = meta.story({
	play: async ({ canvas, args, userEvent }) => {
		await expect(canvas.getByRole("radio", { name: "Month" })).toBeChecked();
		await userEvent.click(canvas.getByRole("radio", { name: "Year" }));
		await expect(args.onPeriodChange).toHaveBeenCalledWith("year");
		const [type] = canvas.getAllByRole("button", { name: "Issues closed" });
		if (type === undefined) {
			throw new Error("No type to open");
		}
		await userEvent.click(type);
		await expect(opened).toHaveBeenCalledWith("mark:type=github.issue");
		await expect(canvas.getByRole("heading", { name: "Data from" })).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: /^By /u })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Show as table" })).toBeNull();
	},
});

/** The same body narrowed to one mark: one type, its chart large, and each bar as a row of a table. */
export const OneType = meta.story({
	args: { state: ready("measures", { type: ["github.issue"] }) },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByRole("button", { name: "Issues closed" })).toBeNull();
		await expect(canvas.getByText("Last 30 days")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Show as table" }));
		const table = canvas.getByRole("table", { name: "Issues closed" });
		await expect(table).toBeVisible();
		await expect(canvas.getAllByRole("row")).toHaveLength(32);
	},
});

/** The card "Open work": the lanes with the oldest item of each. A lane opens the body for that lane. */
export const OpenWork = meta.story({
	args: { state: ready("openRequests") },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Pull requests", level: 4 })).toBeVisible();
		const [lane] = canvas.getAllByRole("button", { name: "Review requested" });
		if (lane === undefined) {
			throw new Error("No lane to open");
		}
		await userEvent.click(lane);
		await expect(opened).toHaveBeenCalledWith(expect.stringContaining("waits=review"));
	},
});

/** Slack and Outline without code: their own counts and places, and no part of a code tool. */
export const SlackAndOutline = meta.story({
	args: {
		state: ready(
			"measures",
			{},
			{
				...OVERVIEW,
				measures: OVERVIEW.measures?.filter(({ provider }) => NO_CODE.has(provider)),
			},
		),
		items: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Messages" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Documents updated" })).toBeVisible();
		await expect(canvas.queryByText(/pull request|merge request|issue/iu)).toBeNull();
		await expect(
			canvas.getAllByRole("heading").map((heading) => heading.textContent),
		).toStrictEqual(["Data from"]);
		await expect(canvas.getByText(/channels/u)).toBeVisible();
		await expect(canvas.getByText(/^Updated/u)).toBeVisible();
	},
});

const places = ready("places").detail.breakdowns ?? [];
const people = ready("newcomers").detail.breakdowns ?? [];

/** Two cuts of the same data under one switch. The people stand by name. */
export const ByPlaceOrPerson = meta.story({
	args: {
		state: {
			status: "ready",
			detail: { period: OVERVIEW.period, breakdowns: [...places, ...people] },
		},
		period: undefined,
		items: undefined,
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: /^By place/u })).toBeVisible();
		await expect(canvas.queryByRole("radio", { name: "Type" })).toBeNull();
		await userEvent.click(canvas.getByRole("radio", { name: "Person" }));
		await expect(canvas.getByRole("heading", { name: /^By person/u })).toBeVisible();
	},
});

/** The card "Time to merge": the steps of each tool. */
export const TimeToMerge = meta.story({
	args: { state: ready("flows") },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("table").length).toBeGreaterThan(0);
	},
});

/** The card of the year: one calendar per tool. A week opens the body for that week. */
export const Year = meta.story({
	args: { state: ready("years"), period: "year" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: "Year" })).toBeChecked();
		await expect(canvas.getByRole("heading", { name: "Data from" })).toBeVisible();
	},
});

export const Phone = meta.story({
	args: { state: ready("measures", { type: ["github.issue"] }) },
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

/** The period switch stays while the chart of another period loads. */
export const Loading = meta.story({
	args: { state: { status: "loading" }, items: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: "Month" })).toBeChecked();
	},
});

export const ErrorState = meta.story({
	name: "Error",
	args: {
		state: { status: "error", error: new Error("Request failed"), onRetry: fn(), pending: false },
		items: undefined,
	},
});
