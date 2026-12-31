import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { periodLabel, previousPeriodLabel } from "@/areas/work/activity/activity-period";
import { chartDays } from "@/areas/work/chart-level";
import { filterText, type WorkQuery } from "@/areas/work/work-address";
import { WorkList } from "@/areas/work/WorkList";
import { InlineLink } from "@/components/ui/inline-link";
import { LevelBlock, LevelBody } from "@/integrations/levels/LevelBody";
import { workType } from "@/integrations/registry";
import { ITEM_KIND } from "@/lib/item-kinds";
import { isVisibleReference } from "@/lib/item-reference";
import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { minutesBefore } from "@/stories/story-clock";
import { overviewWorld, worldOverview } from "@/stories/world-overview";
import { itemReference, itemsIn } from "@/stories/world/world-api";

import { type ChartDetailTarget, type ChartPeriod, chartDetailOf } from "./chart-detail";
import { ChartDetail, type ChartDetailProps } from "./ChartDetail";
import type { WorkOverviewData } from "./work-overview";

const opened = fn();
const link = (target: string) => (
	<InlineLink
		tone="inherit"
		onClick={() => {
			opened(target);
		}}
	/>
);

const WORLD = overviewWorld();
const DAYS = { week: 7, month: 30, quarter: 90, year: 365 } as const satisfies Record<
	ChartPeriod,
	number
>;
const NO_CODE = new Set(["SLACK", "OUTLINE"]);
const ISSUES = { type: ["github.issue"] } satisfies WorkQuery;

/** The counts of the world over a period of the switch, under the names that the page gives that period. */
function overviewOf(period: ChartPeriod): WorkOverviewData {
	const days = chartDays(
		{ period, query: {} },
		{ kind: "preset", preset: "30d" },
		WORLD.now,
	).period;
	const overview = worldOverview(WORLD, { days: DAYS[period] });
	return {
		...overview,
		period: {
			...overview.period,
			label: periodLabel(days),
			previous: previousPeriodLabel(days),
		},
	};
}

const OVERVIEW = overviewOf("month");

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

interface WorldDetailProps extends ChartDetailProps {
	chart: ChartDetailTarget["chart"];
	query?: WorkQuery;
	/** The tools whose counts the story keeps. */
	only?: ReadonlySet<string>;
}

/** The detail of a chart of the world. The numbers follow the switch, as the read of the host does. */
function WorldDetail({ chart, query, only, ...args }: WorldDetailProps) {
	return (
		<Stateful initial={args.period ?? "month"}>
			{(period, setPeriod) => {
				const overview = overviewOf(period);
				const measures =
					only === undefined
						? overview.measures
						: overview.measures?.filter(({ provider }) => only.has(provider));
				return (
					<ChartDetail
						{...args}
						state={ready(chart, query, { ...overview, measures })}
						period={period}
						onPeriodChange={(next) => {
							setPeriod(next);
							args.onPeriodChange?.(next);
						}}
					/>
				);
			}}
		</Stateful>
	);
}

/**
 * The work behind a count of one type, as the level lists it: the issues of the world that closed
 * in the period, the last one first, in the rows of their tool. They are the issues that the
 * count of the period counts.
 */
const ISSUE_ROWS = itemsIn(WORLD, { tool: "GITHUB", readableOnly: true })
	.flatMap((item) => {
		const { closedAt } = item;
		const { span } = OVERVIEW.period;
		const reference = itemReference(WORLD, item);
		return item.kind === ITEM_KIND.issue &&
			closedAt !== undefined &&
			span !== undefined &&
			closedAt >= span.from &&
			closedAt <= span.to &&
			isVisibleReference(reference)
			? [
					{
						id: reference.itemId ?? reference.id,
						kind: reference.kind,
						tool: reference.origin.provider,
						reference,
						labels: [],
						people: [],
						lastEventAt: closedAt,
					},
				]
			: [];
	})
	.sort((a, b) => b.lastEventAt.getTime() - a.lastEventAt.getTime());
const issueRows = (
	<LevelBlock title="Work">
		<WorkList
			state={{ status: "ready", page: { content: ISSUE_ROWS } }}
			itemLink={(id) => link(`item:${id}`)}
		/>
	</LevelBlock>
);

/**
 * The body of the level that a chart of the overview opens in the drawer, in the width of the
 * drawer. A card and one mark of a card open the same body: only the data differs. Every part is
 * there only when it has data. The level has its header, and it lists the work behind a count
 * that names one type.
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
	},
});

/**
 * The card "Activity" as it opens, on the period of the page: one chart per type under its tool,
 * each with its count and, where it differs, the count of the period before.
 */
export const Activity = meta.story({
	render: (args) => <WorldDetail {...args} chart="measures" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: "30 days" })).toBeChecked();
		await expect(canvas.getAllByText("Last 30 days").length).toBeGreaterThan(0);
		await expect(canvas.getAllByRole("button", { name: "Issues closed" }).length).toBeGreaterThan(
			0,
		);
		await expect(canvas.getByRole("heading", { name: "Data from" })).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: /^By /u })).toBeNull();
		await expect(canvas.queryByRole("heading", { name: "Work" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Show as table" })).toBeNull();
	},
});

/** Another period: the numbers are those of the period that the switch names. */
export const Periods = meta.story({
	render: (args) => <WorldDetail {...args} chart="measures" />,
	play: async ({ canvas, args, userEvent }) => {
		await userEvent.click(canvas.getByRole("radio", { name: "90 days" }));
		await expect(args.onPeriodChange).toHaveBeenCalledWith("quarter");
		await expect(canvas.getAllByText("Last 90 days").length).toBeGreaterThan(0);
		await expect(canvas.getAllByText("Previous 90 days").length).toBeGreaterThan(0);
		await expect(canvas.queryByText("Last 30 days")).toBeNull();
	},
});

/** A type opens the same body for that type alone. */
export const TypeLink = meta.story({
	render: (args) => <WorldDetail {...args} chart="measures" />,
	play: async ({ canvas, userEvent }) => {
		const [type] = canvas.getAllByRole("button", { name: "Issues closed" });
		if (type === undefined) {
			throw new Error("No type to open");
		}
		await userEvent.click(type);
		await expect(opened).toHaveBeenCalledWith("mark:type=github.issue");
	},
});

/** The same body narrowed to one mark: one type, its chart large, and each bar as a row of a table. */
export const OneType = meta.story({
	render: (args) => <WorldDetail {...args} chart="measures" query={ISSUES} />,
	args: { items: issueRows },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByRole("button", { name: "Issues closed" })).toBeNull();
		// The count of the period, the rows of the list and the days of the table are the same issues.
		await expect(canvas.getByText("Last 30 days").nextElementSibling?.textContent).toBe(
			String(ISSUE_ROWS.length),
		);
		const work = within(canvas.getByRole("region", { name: "Work" }));
		await expect(work.getAllByRole("listitem")).toHaveLength(ISSUE_ROWS.length);
		await userEvent.click(canvas.getByRole("button", { name: "Show as table" }));
		const table = canvas.getByRole("table", { name: "Issues closed" });
		await expect(table).toBeVisible();
		const days = within(table).getAllByRole("row").slice(1);
		await expect(days).toHaveLength(31);
		let byDay = 0;
		for (const day of days) {
			byDay += Number(day.lastElementChild?.textContent);
		}
		await expect(byDay).toBe(ISSUE_ROWS.length);
	},
});

/** The card "Open work": the lanes with the age of the oldest request of each. A lane opens the body for that lane. */
export const OpenWork = meta.story({
	render: (args) => <WorldDetail {...args} chart="openRequests" />,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Pull requests", level: 4 })).toBeVisible();
		const [lane] = canvas.getAllByRole("button", { name: "Review requested" });
		if (lane === undefined) {
			throw new Error("No lane to open");
		}
		await expect(lane.closest("li")).toHaveTextContent(/Review requested\s*\d+\s*Oldest \d/u);
		await userEvent.click(lane);
		await expect(opened).toHaveBeenCalledWith("mark:type=github.pull_request&status=review");
	},
});

/** The detail of one lane: the query of the level holds the lane, so the body draws only that lane of its type. */
export const OneLane = meta.story({
	render: (args) => (
		<WorldDetail
			{...args}
			chart="openRequests"
			query={{ type: ["github.pull_request"], status: ["review"] }}
		/>
	),
	play: async ({ canvas }) => {
		await expect(
			canvas.getAllByRole("heading", { level: 4 }).map((heading) => heading.textContent),
		).toStrictEqual(["Pull requests"]);
		await expect(
			within(canvas.getByRole("list", { name: "Open pull requests" })).getAllByRole("listitem"),
		).toHaveLength(1);
	},
});

/** Slack and Outline without code: their own counts and places, and no part of a code tool. */
export const SlackAndOutline = meta.story({
	render: (args) => <WorldDetail {...args} chart="measures" only={NO_CODE} />,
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
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: /^By place/u })).toBeVisible();
		await expect(canvas.queryByRole("radio", { name: "Type" })).toBeNull();
		await userEvent.click(canvas.getByRole("radio", { name: "Person" }));
		await expect(canvas.getByRole("heading", { name: /^By person/u })).toBeVisible();
	},
});

/**
 * The card "Time to merge": for each tool, how long its requests that merged in the period took to
 * their first review and to their merge. A median opens the requests that it is the median of.
 */
export const TimeToMerge = meta.story({
	render: (args) => <WorldDetail {...args} chart="flows" />,
	play: async ({ canvas, userEvent }) => {
		const table = within(canvas.getByRole("table", { name: "Time to merge" }));
		const rows = table.getAllByRole("row");
		await expect(rows.map((row) => row.firstElementChild?.textContent)).toStrictEqual([
			"Pull requests on GitHub",
			"Time to first review",
			"Time to merge",
			"Merge requests on GitLab",
			"Time to first review",
			"Time to merge",
		]);
		// The columns of a type: no median of a period before stands among them.
		await expect(
			[...(rows[0]?.children ?? [])].slice(1).map((head) => head.textContent),
		).toStrictEqual(["Median", "Middle 50%", "Pull requests"]);
		opened.mockClear();
		const [median] = table.getAllByRole("button");
		if (median === undefined) {
			throw new Error("No median to open");
		}
		await userEvent.click(median);
		await expect(opened).toHaveBeenCalledWith(expect.stringContaining("measure=first-review"));
	},
});

/** A period in which no request merged: the type keeps its head and says so, with no figure and no zero. */
export const TimeToMergeNothingMerged = meta.story({
	args: {
		state: {
			status: "ready",
			detail: {
				period: OVERVIEW.period,
				chart: {
					form: "steps",
					flows: [
						{
							key: "github.pull_request",
							title: "Pull requests",
							provider: "GITHUB",
							kind: ITEM_KIND.pullRequest,
							steps: [
								{ key: "first-review", label: "Time to first review", count: 0, query: "first" },
								{ key: "merge", label: "Time to merge", count: 0, query: "merge" },
							],
						},
					],
				},
			},
		},
		period: undefined,
	},
	play: async ({ canvas }) => {
		const table = within(canvas.getByRole("table", { name: "Time to merge" }));
		await expect(table.getByText("No merged pull requests in this period")).toBeVisible();
		await expect(table.queryByText("Time to merge")).toBeNull();
		await expect(table.queryByRole("button")).toBeNull();
	},
});

/**
 * The card of the year: one calendar per type of work, under its tool. A week opens the body for
 * that week. The calendar counts a year, so it has no period switch.
 */
export const Year = meta.story({
	args: { state: ready("years", {}, overviewOf("year")), period: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("radio")).toBeNull();
		await expect(canvas.getByRole("heading", { name: "Merge requests", level: 4 })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Threads", level: 4 })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Data from" })).toBeVisible();
	},
});

/** The code reviews: the merged requests of each tool with a review of a person, and those without. */
export const CodeReviews = meta.story({
	args: { state: ready("reviewing", {}, overviewOf("quarter")) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Merged pull requests")).toBeVisible();
		await expect(canvas.getByText("Merged merge requests")).toBeVisible();
		await expect(
			canvas.getAllByRole("button", { name: /Reviewed by a person$/u })[0],
		).toBeVisible();
	},
});

export const Phone = meta.story({
	render: (args) => <WorldDetail {...args} chart="measures" query={ISSUES} />,
	args: { items: issueRows },
	globals: { viewport: { value: "phone390" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

/** The period switch stays while the chart of another period loads. */
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: "30 days" })).toBeChecked();
	},
});

export const ErrorState = meta.story({
	name: "Error",
	args: {
		state: { status: "error", error: new Error("Request failed"), onRetry: fn(), pending: false },
	},
});
