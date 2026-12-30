import type { ActivityCoverage, ActivityWork } from "@/api/types.gen";
import { describeRef, describeText, referenceScope } from "@/integrations/items/ladder";
import { isAvailableReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { hasText } from "@/lib/text";

import { actionPhrase, goneWork } from "./activity-kind-defs";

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
	const workScope = referenceScope(items.flatMap(({ work }) => (work ? [work.reference] : [])));
	const peopleScope = referenceScope(
		options.people ? items.flatMap((item) => item.people.map((user) => user.reference)) : [],
	);
	const lines = items.map(({ work, actions, people }) => {
		const reference = work?.reference;
		const title = reference
			? describeText(reference, "placed", undefined, workScope)
			: goneWork(actions.map((action) => action.kind));
		const url = isAvailableReference(reference)
			? describeRef(reference, "placed", workScope).href
			: undefined;
		const details = [actions.map(actionPhrase).join(", ")];
		if (options.people && people.length > 0) {
			details.push(
				people
					.map((person) => describeText(person.reference, "named", undefined, peopleScope))
					.join(", "),
			);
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
	const notes = scopeNotes(items.length, options);
	return {
		text: [`## ${escapeMarkdown(options.title)}`, "", ...notes, "", ...markdownLines].join("\n"),
		html: `<h2>${escapeHtml(options.title)}</h2><p>${notes.map(escapeHtml).join("<br>")}</p><ul>${htmlItems.join("")}</ul>`,
		count: items.length,
	};
}
