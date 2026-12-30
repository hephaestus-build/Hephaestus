import type {
	ActivityCoverage,
	ActivityWork,
	GetSourceActivityResponse,
	ProviderReference,
} from "@/api/types.gen";
import { describeRef, describeText, referenceScope, refKey } from "@/integrations/items/ladder";
import { count as countPhrase } from "@/integrations/items/phrasing";
import { byProvider } from "@/integrations/registry";
import { isAvailableReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { capitalise, hasText } from "@/lib/text";

import { actionPhrase, goneWork } from "./activity-kind-defs";
import { hasActivityName } from "./timeline-events";

/**
 * Whose work a copy lists, and of which category, as its heading names it before the range:
 * "Reviews · Ada Lovelace", "Platform / Payments", "Activity" for your own.
 */
export function workLogTitle(...parts: readonly (string | undefined)[]): string {
	return parts.filter((part) => part !== undefined && hasText(part)).join(" · ");
}

export interface WorkLogMarkdownOptions {
	/** The heading after `##`: "Reviews · Ada Lovelace, 21–27 September 2026". */
	title: string;
	/** Several people's work: each line ends with whom it counts for. */
	people: boolean;
	/** The time zone of the days in the title. */
	timeZone: string;
	coverage: ActivityCoverage;
}

/** "12 items", as the copy, its button and its confirmation count the pieces of work. */
export const itemCount = (count: number): string =>
	`${formatNumber(count)} ${count === 1 ? "item" : "items"}`;

/** What the list covers and what it leaves out, so a pasted copy says it without the page. */
function scopeNotes(count: number, { timeZone, coverage }: WorkLogMarkdownOptions): string[] {
	const incomplete = coverage.totalRepositories - coverage.completeRepositories;
	return [
		`${itemCount(count)}. Days are in ${timeZone} time.`,
		"Only repositories that you may read are included.",
		...(incomplete > 0
			? [
					`The history of ${formatNumber(incomplete)} of ${formatNumber(coverage.totalRepositories)} ${coverage.totalRepositories === 1 ? "repository" : "repositories"} is not complete yet, so work can be missing.`,
				]
			: []),
	];
}

/** The same list twice: Markdown for a text field, HTML for a rich one. */
export interface CopiedList {
	/** The Markdown. */
	text: string;
	html: string;
	/** How many pieces of work it lists. */
	count: number;
	firstPageOnly?: boolean;
}

export const SOURCE_COPY_SIZE = 50;

export function copyCount({ count, firstPageOnly }: Pick<CopiedList, "count" | "firstPageOnly">) {
	if (firstPageOnly !== true) {
		return itemCount(count);
	}
	const limit = `first ${itemCount(SOURCE_COPY_SIZE)}`;
	return count === SOURCE_COPY_SIZE ? limit : `${itemCount(count)} from the ${limit}`;
}

/** Escape titles, labels, names and places before a Markdown reader interprets them. */
const MARKDOWN_SPECIAL = /[\\`*_~[\]<>]|&(?=#?\w+;)/gu;

const escapeMarkdown = (text: string): string =>
	text.replaceAll(/[\r\n]+/gu, " ").replaceAll(MARKDOWN_SPECIAL, String.raw`\$&`);

/** A URL inside `( )`: a bracket or a space in it would end the link early. */
const markdownUrl = (url: string): string =>
	url.replaceAll("(", "%28").replaceAll(")", "%29").replaceAll(" ", "%20");

const HTML_ENTITIES: Record<string, string> = {
	"&": "&amp;",
	"<": "&lt;",
	">": "&gt;",
	'"': "&quot;",
	"'": "&#39;",
};

const escapeHtml = (text: string): string =>
	text.replaceAll(/[&<>"']/gu, (char) => HTML_ENTITIES[char] ?? char);

/** The same authorized references and actions feed both clipboard formats. */
export function workLogMarkdown(
	items: readonly ActivityWork[],
	options: WorkLogMarkdownOptions,
): CopiedList {
	const rows = items.map(({ work, actions, people }) => ({
		reference: work?.reference,
		fallback: goneWork(actions.map((action) => action.kind)),
		actions: actions.map(actionPhrase),
		people: options.people ? people.map((person) => person.reference) : [],
	}));
	return clipboardList(rows, options.title, scopeNotes(items.length, options));
}

/** Preserve the order and omission counts of a single page across tools. */
export function sourceActivityMarkdown(
	page: GetSourceActivityResponse,
	options: Omit<WorkLogMarkdownOptions, "coverage">,
): CopiedList {
	const rows = page.content
		.filter((item) => isAvailableReference(item.reference))
		.map(({ reference, scm, actions, occurrences, omitted }) => {
			const nouns = byProvider.get(reference.origin.provider)?.activityNouns;
			const actors =
				scm?.people.map((person) => person.reference).filter(isAvailableReference) ??
				occurrences.map((event) => event.actor);
			const named = actors.filter(hasActivityName);
			return {
				reference,
				actions: scm
					? scm.actions.map(actionPhrase)
					: actions.map(({ kind, count }) =>
							countPhrase(count, nouns?.get(kind) ?? { one: "event", many: "events" }),
						),
				people: options.people
					? [...new Map(named.map((actor) => [refKey(actor), actor])).values()]
					: [],
				omitted,
			};
		});
	const firstPageOnly = page.nextCursor !== undefined;
	const quantity = copyCount({ count: rows.length, firstPageOnly });
	const notes = [`${capitalise(quantity)}. Days are in ${options.timeZone} time.`];
	return { ...clipboardList(rows, options.title, notes), firstPageOnly };
}

interface CopyRow {
	reference?: ProviderReference;
	fallback?: string;
	actions: string[];
	people: ProviderReference[];
	omitted?: number;
}

function clipboardList(rows: CopyRow[], heading: string, notes: string[]): CopiedList {
	const workScope = referenceScope(rows.flatMap(({ reference }) => (reference ? [reference] : [])));
	const peopleScope = referenceScope(rows.flatMap((row) => row.people));
	const lines = rows.map(({ reference, fallback, actions, people, omitted = 0 }) => {
		const title = reference
			? describeText(reference, "placed", undefined, workScope)
			: (fallback ?? "Work unavailable");
		const url = isAvailableReference(reference)
			? describeRef(reference, "placed", workScope).href
			: undefined;
		const details = actions.length > 0 ? [actions.join(", ")] : [];
		if (people.length > 0) {
			details.push(
				people.map((person) => describeText(person, "named", undefined, peopleScope)).join(", "),
			);
		}
		if (omitted > 0) {
			details.push(`${countPhrase(omitted, { one: "event", many: "events" })} omitted`);
		}
		return { title, url, details };
	});
	const markdownLines = lines.map(({ title, url, details }) => {
		const label = escapeMarkdown(title);
		const head = url === undefined ? label : `[${label}](${markdownUrl(url)})`;
		return `- ${[head, ...details.map(escapeMarkdown)].join(" · ")}`;
	});
	const htmlItems = lines.map(({ title, url, details }) => {
		const label = escapeHtml(title);
		const head = url === undefined ? label : `<a href="${escapeHtml(url)}">${label}</a>`;
		return `<li>${[head, ...details.map(escapeHtml)].join(" · ")}</li>`;
	});
	return {
		text: [`## ${escapeMarkdown(heading)}`, "", ...notes, "", ...markdownLines].join("\n"),
		html: `<h2>${escapeHtml(heading)}</h2><p>${notes.map(escapeHtml).join("<br>")}</p><ul>${htmlItems.join("")}</ul>`,
		count: rows.length,
	};
}
