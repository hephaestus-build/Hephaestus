import type { ActivityPeople, SourceActivitySummary } from "@/api/types.gen";
import { activitySources } from "@/areas/work/activity/activity-source";
import { type OverviewReads, overviewFromReads } from "@/areas/work/overview/overview-reads";
import { adapters, byProvider, workType } from "@/integrations/registry";

import { capitalise } from "@/lib/text";

import { spanOf } from "./activity-story-data";
import { daysBefore } from "./story-clock";
import { TOOLS } from "./world/world-types";
import { yearOfWork } from "./year-of-work";

/** The reads behind the charts of the Work page, for the stories of both of its scopes. */

export const OVERVIEW_PERIOD = { label: "Last 90 days", previous: "Previous 90 days" };
const SPAN = spanOf("90d");
/** The server counts by UTC day. */
const utcDay = (days: number) => {
	const day = daysBefore(days);
	return new Date(Date.UTC(day.getUTCFullYear(), day.getUTCMonth(), day.getUTCDate()));
};
export const CHAT = { provider: "SLACK", sourceKey: "slack:T1", name: "Slack" };

/** What the chat tool counted, day by day: more in this period than in the one before. */
export const CHAT_SUMMARY: SourceActivitySummary = {
	current: {
		...SPAN,
		counts: [3, 9, 20, 34, 48, 61, 75].flatMap((day, index) => [
			{ origin: CHAT, kind: "CREATED", day: utcDay(day), count: 2 + (index % 3) },
			{ origin: CHAT, kind: "REPLIED", day: utcDay(day), count: 5 + index },
		]),
	},
	previous: {
		from: daysBefore(180),
		to: SPAN.from,
		counts: [
			{ origin: CHAT, kind: "CREATED", day: utcDay(120), count: 9 },
			{ origin: CHAT, kind: "REPLIED", day: utcDay(120), count: 31 },
		],
	},
};

export const DOCS = { provider: "OUTLINE", sourceKey: "outline:1", name: "Outline" };

/** Each tool's own words for what it counts. */
const COUNT_WORDS: Record<string, Record<string, string>> = {
	[CHAT.provider]: { CREATED: "First messages", REPLIED: "Replies" },
	[DOCS.provider]: { CREATED: "Documents created", UPDATED: "Documents updated" },
};

/** A workspace with a chat tool and a document tool, and no tool with code. */
export const NO_CODE_SUMMARY: SourceActivitySummary = {
	current: {
		...SPAN,
		counts: [
			...CHAT_SUMMARY.current.counts,
			...[5, 12, 30, 44, 70].flatMap((day, index) => [
				{ origin: DOCS, kind: "CREATED", day: utcDay(day), count: 1 + (index % 2) },
				{ origin: DOCS, kind: "UPDATED", day: utcDay(day), count: 3 + index },
			]),
		],
	},
	previous: {
		from: daysBefore(180),
		to: SPAN.from,
		counts: [
			{ origin: CHAT, kind: "CREATED", day: utcDay(120), count: 9 },
			{ origin: CHAT, kind: "REPLIED", day: utcDay(120), count: 31 },
			{ origin: DOCS, kind: "UPDATED", day: utcDay(120), count: 12 },
		],
	},
};
/** A year of one type: one to `most` pieces of work on every `step`th day. */
const yearOfDays = (
	provider: string,
	key: string,
	noun: { one: string; many: string },
	[step, most]: readonly [number, number],
) =>
	yearOfWork(
		{ key, provider, noun, label: capitalise(noun.many) },
		{ from: utcDay(364), to: utcDay(-1) },
		Array.from({ length: Math.floor(360 / step) }, (_, index) =>
			Array.from({ length: 1 + (index % most) }, (__, item) => ({
				itemId: `${index}-${item}`,
				at: utcDay(3 + index * step),
			})),
		).flat(),
	);
/** The calendar of the chat tool. */
export const CHAT_YEAR = yearOfDays(
	CHAT.provider,
	"slack.thread",
	{ one: "thread", many: "threads" },
	[9, 5],
);
export const NO_CODE_YEAR = [
	...CHAT_YEAR,
	...yearOfDays(DOCS.provider, "outline.document", { one: "document", many: "documents" }, [14, 4]),
];
export const noCodeSources = activitySources(
	[
		{ origin: CHAT, url: "https://acme.slack.com" },
		{ origin: DOCS, url: "https://docs.acme.example" },
	].map((tool) => ({
		availability: "AVAILABLE" as const,
		kind: "tool",
		noun: { one: "tool", many: "tools" },
		...tool,
	})),
);

/** The overview as the route makes it from its reads, with each tool's words as the tool gives them. */
export function overviewOf(reads: {
	people?: ActivityPeople;
	summary?: SourceActivitySummary;
	years?: OverviewReads["years"];
	sources?: OverviewReads["sources"];
}) {
	return overviewFromReads({
		period: OVERVIEW_PERIOD,
		...reads,
		activityLabel: (provider, kind) => COUNT_WORDS[provider]?.[kind],
		workType,
	});
}

/** The names of the tools in the order of the registry. */
export const TOOL_NAMES = adapters.map(({ name }) => name);

/** The names on the cards of the tools, in the order that the page draws them. */
export const toolCardNames = (page: HTMLElement) =>
	Array.from(page.querySelectorAll("[data-slot=card-title]"), (title) => title.textContent).filter(
		(name) => TOOL_NAMES.includes(name),
	);

/** The five tools of the story world as the sources of a workspace, for the filter of the tool. */
export const worldSources = TOOLS.map((provider) => ({
	provider,
	sourceKey: provider.toLowerCase(),
	name: byProvider.get(provider)?.name ?? provider,
}));
