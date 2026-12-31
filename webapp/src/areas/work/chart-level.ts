import { subDays } from "date-fns";

import { fromDayParam } from "@/lib/date-range-search";
import { hasText } from "@/lib/text";

import type { ActivityPeriod } from "./activity/activity-period";
import type { ChartPeriod } from "./overview/chart-detail";
import { OVERVIEW_ORDER, type OverviewBlock } from "./overview/overview-order";
import { filtersOf, filterText, type WorkQuery } from "./work-address";

/**
 * What the id of a list level names: the work of a query, and for the detail of a chart also the
 * chart, the tool of its card and the period of its switch. The id is these parts and then the
 * text of the query: `chart=measures&provider=SLACK&period=month&type=slack.message`.
 */
export interface ChartLevel {
	/** The chart of the overview that the level details. Without it the level lists work only. */
	chart?: OverviewBlock;
	/** The tool of the card, where the card holds one tool. */
	provider?: string;
	/** The period of the switch. Left out, the detail starts with the period of the page. */
	period?: ChartPeriod;
	query: WorkQuery;
}

const PARTS = new Set(["chart", "provider", "period"]);

// The names of the switch, here so that a link to a level does not load the detail of a chart.
const PERIODS = ["week", "month", "quarter", "year"] as const satisfies readonly ChartPeriod[];

/** The level that an id names. A chart that the overview does not have leaves a list of work. */
export function chartLevelOf(id: string): ChartLevel {
	const pairs = [...new URLSearchParams(id)];
	const part = (key: string) => pairs.find(([name]) => name === key)?.[1];
	const query = filtersOf(
		new URLSearchParams(pairs.filter(([name]) => !PARTS.has(name))).toString(),
	);
	const chart = OVERVIEW_ORDER.find((block) => block === part("chart"));
	if (chart === undefined) {
		return { query };
	}
	const provider = part("provider");
	return {
		chart,
		provider: hasText(provider) ? provider : undefined,
		period: PERIODS.find((period) => period === part("period")),
		query,
	};
}

/** The id of a level: the same parts always give the same text. */
export function chartLevelId({ chart, provider, period, query }: ChartLevel): string {
	const parts = new URLSearchParams();
	if (chart !== undefined) {
		parts.set("chart", chart);
		if (provider !== undefined) {
			parts.set("provider", provider);
		}
		if (period !== undefined) {
			parts.set("period", period);
		}
	}
	return [parts.toString(), filterText(query)].filter(hasText).join("&");
}

/** The period of the page that a period of the switch stands for. A week is no period of the page. */
export const CHART_PRESETS = { month: "30d", quarter: "90d", year: "1y" } as const;

function pagePeriod(page: ActivityPeriod): ChartPeriod {
	const named =
		page.kind === "preset"
			? PERIODS.find((period) => period !== "week" && CHART_PRESETS[period] === page.preset)
			: undefined;
	// The switch has no "All time" and no days of the reader's own choice.
	return named ?? "quarter";
}

/**
 * The days that the detail of a chart counts. A level narrowed to a bar or a week counts the days
 * of that mark, `to` being the first day after it, and has no period of the switch. The calendar
 * of the year counts the last year and has no period of the switch either. Every other level
 * counts its period, which starts as the period of the page and ends today.
 */
export function chartDays(
	{ chart, period, query }: Pick<ChartLevel, "chart" | "period" | "query">,
	page: ActivityPeriod,
	today: Date,
): { named?: ChartPeriod; period: ActivityPeriod } {
	const from = fromDayParam(query.from);
	const after = fromDayParam(query.to);
	if (from !== undefined && after !== undefined && from < after) {
		return { period: { kind: "custom", from, to: subDays(after, 1) } };
	}
	if (chart === "years") {
		return { period: { kind: "preset", preset: "1y" } };
	}
	const named = period ?? pagePeriod(page);
	return {
		named,
		period:
			named === "week"
				? { kind: "custom", from: subDays(today, 6), to: today }
				: { kind: "preset", preset: CHART_PRESETS[named] },
	};
}
