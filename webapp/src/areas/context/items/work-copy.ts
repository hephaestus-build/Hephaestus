import type { CursorPageDtoWorkItemRow } from "@/api/types.gen";
import { UTC_DAYS_NOTE } from "@/components/patterns/metrics/time-buckets";
import { describeRef, describeText, referenceScope } from "@/domain/items/ladder";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { formatUtcShortDay } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import { capitalise } from "@/lib/text";

/** The same list twice: Markdown for a text field, HTML for a rich one. */
export interface CopiedList {
	/** The Markdown. */
	text: string;
	html: string;
	/** How many pieces of work it lists. */
	count: number;
	/** More work matches than the copy lists. */
	cut: boolean;
}

/** The most items that one copy lists. */
export const WORK_COPY_LIMIT = 1000;

/** "12 items", as the copy, its button and its confirmation count the pieces of work. */
export function copyCount({ count, cut }: Pick<CopiedList, "count" | "cut">) {
	const items = `${formatNumber(count)} ${count === 1 ? "item" : "items"}`;
	return cut ? `first ${items}` : items;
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

/**
 * The work of a list, one line for each item in the order of the server: its name with
 * a link, its author where the work is of several people, and the day of its last activity.
 */
export function workCopy(
	{ content, nextCursor }: CursorPageDtoWorkItemRow,
	{ title, people }: { title: string; people: boolean },
): CopiedList {
	const workScope = referenceScope(content.map(({ reference }) => reference));
	const lines = content.map((row) => ({
		name: describeText(row.reference, "placed", undefined, workScope),
		url: isAvailableReference(row.reference)
			? describeRef(row.reference, "placed", workScope).href
			: undefined,
		details: [
			...(people
				? row.people.flatMap(({ person, role }) => (role === "author" ? [person.name] : []))
				: []),
			...(row.lastEventAt ? [`last activity ${formatUtcShortDay(row.lastEventAt)}`] : []),
		],
	}));
	const copied = { count: content.length, cut: nextCursor !== undefined };
	const notes = [
		`${capitalise(copyCount(copied))}. ${UTC_DAYS_NOTE}`,
		...(copied.cut ? ["More work matches than this list shows."] : []),
		"Only work that you may read is included.",
	];
	const markdownLines = lines.map(({ name, url, details }) => {
		const label = escapeMarkdown(name);
		const head = url === undefined ? label : `[${label}](${markdownUrl(url)})`;
		return `- ${[head, ...details.map(escapeMarkdown)].join(" · ")}`;
	});
	const htmlItems = lines.map(({ name, url, details }) => {
		const label = escapeHtml(name);
		const head = url === undefined ? label : `<a href="${escapeHtml(url)}">${label}</a>`;
		return `<li>${[head, ...details.map(escapeHtml)].join(" · ")}</li>`;
	});
	return {
		...copied,
		text: [`## ${escapeMarkdown(title)}`, "", ...notes, "", ...markdownLines].join("\n"),
		html: `<h2>${escapeHtml(title)}</h2><p>${notes.map(escapeHtml).join("<br>")}</p><ul>${htmlItems.join("")}</ul>`,
	};
}
