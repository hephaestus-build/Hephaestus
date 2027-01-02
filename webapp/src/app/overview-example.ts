import { adapters, byProvider } from "@/domain/integrations/registry";
import { ITEM_KIND } from "@/domain/items/item-kinds";
import { capitalise } from "@/lib/text";
import type {
	OverviewMeasure,
	WorkOverviewData,
} from "@/modules/context/queries/overview/work-overview";

import { daysBefore } from "@/stories/story-clock";
import { TOOLS } from "@/stories/world/world-types";
import { spanOf } from "./activity-example";
import { yearOfWork } from "./year-of-work-example";

/** The reads behind the charts of the Work page, for the stories of both of its scopes. */

export const OVERVIEW_PERIOD = { label: "Last 90 days", previous: "Previous 90 days" };
const SPAN = spanOf("90d");
/** The server counts by UTC day. */
const utcDay = (days: number) => {
	const day = daysBefore(days);
	return new Date(Date.UTC(day.getUTCFullYear(), day.getUTCMonth(), day.getUTCDate()));
};
export const CHAT = { provider: "SLACK", sourceKey: "slack:T1", name: "Slack" };

/** One count over the period: how many pieces of work were active on each of these days before today. */
const countOf = (
	provider: string,
	kind: string,
	[type, event]: readonly [string, string],
	noun: { one: string; many: string },
	days: ReadonlyMap<number, number>,
	{ total, previous }: { total: number; previous: number },
): OverviewMeasure => ({
	key: `${type}.${event.toLowerCase()}`,
	provider,
	kind,
	noun,
	label: capitalise(noun.many),
	total,
	previous,
	bucket: "DAY",
	buckets: Array.from({ length: 90 }, (_, index) => ({
		start: utcDay(89 - index).getTime(),
		count: days.get(89 - index) ?? 0,
	})),
	query: `event=${event}&of=activity&type=${type}`,
});

/** What the chat tool counted, day by day: more in this period than in the one before. */
export const CHAT_MEASURES = [
	countOf(
		CHAT.provider,
		ITEM_KIND.thread,
		["slack.thread", "MESSAGE"],
		{ one: "thread with a new message", many: "threads with new messages" },
		new Map([3, 9, 20, 34, 48, 61, 75].map((day, index) => [day, 5 + index])),
		{ total: 41, previous: 31 },
	),
];

export const DOCS = { provider: "OUTLINE", sourceKey: "outline:1", name: "Outline" };

/** A workspace with a chat tool and a document tool, and no tool with code. */
export const NO_CODE_MEASURES = [
	...CHAT_MEASURES,
	countOf(
		DOCS.provider,
		ITEM_KIND.document,
		["outline.document", "PUBLISHED"],
		{ one: "published document", many: "published documents" },
		new Map([5, 12, 30, 44, 70].map((day, index) => [day, 1 + (index % 2)])),
		{ total: 7, previous: 0 },
	),
	countOf(
		DOCS.provider,
		ITEM_KIND.document,
		["outline.document", "REVISED"],
		{ one: "revised document", many: "revised documents" },
		new Map([5, 12, 30, 44, 70].map((day, index) => [day, 3 + index])),
		{ total: 19, previous: 12 },
	),
];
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

/** The overview as the route makes it from its reads, with each tool's words as the tool gives them. */
export function overviewOf(
	blocks: Pick<WorkOverviewData, "measures" | "gaps" | "years">,
): WorkOverviewData {
	return { period: { ...OVERVIEW_PERIOD, span: SPAN }, ...blocks };
}

/** The names of the tools in the order of the registry. */
export const TOOL_NAMES = adapters.map(({ name }) => name);

/** The names on the cards of the tools, in the order that the page draws them. */
export const toolCardNames = (page: HTMLElement) =>
	Array.from(page.querySelectorAll("[data-slot=card-title]"), (title) => title.textContent).filter(
		(name) => TOOL_NAMES.includes(name),
	);

/** The five tools of the story world, for the filter of the tool. */
export const worldTools = TOOLS.map((key) => ({ key, name: byProvider.get(key)?.name ?? key }));
