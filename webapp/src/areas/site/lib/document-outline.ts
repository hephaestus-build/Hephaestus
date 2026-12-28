import { asDate, formatCalendarDate } from "@/lib/dates";

export interface DocumentSection {
	id: string;
	label: string;
	markdown: string;
}

export interface DocumentOutline {
	/** The document's own title, when its first line is one. */
	title: string | undefined;
	/** The text above the first section. */
	intro: string;
	sections: DocumentSection[];
	facts: DocumentFacts;
}

/** What a reader looks for first. A fact that the document does not state in a known form is absent. */
export interface DocumentFacts {
	updated?: string;
	responsible?: string;
	contact?: string;
}

const FENCE = /^\s*(?:```|~~~)/u;
const TITLE = /^\s*#\s+(?<title>[^\n]+)\n?/u;
const SECTION = /^##?\s+(?<label>.+?)\s*#*$/u;
/** `[name]: address` serves the whole document, so each part of it gets a copy. */
const LINK_DEFINITION = /^ {0,3}\[[^\]]+\]:\s*\S+/u;

const UPDATED = /^[\W_]*last updated:?[\W_]*(?<date>[\p{L}\p{N}][\p{L}\p{N} ,./-]*[\p{L}\p{N}])/imu;
const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/u;
const RESPONSIBLE = /controller|responsib/iu;
/** The first line of an address, which Markdown breaks with two spaces or a backslash. */
const ADDRESS = /^(?<name>\S.*?)(?: {2,}|\\)$/mu;
const EMAIL = /[\w.+-]+@[\w-]+(?:\.[\w-]+)+/u;

/** What the page needs of an operator's Markdown to give it one title, its contents and its facts. */
export function documentOutline(markdown: string): DocumentOutline {
	const title = TITLE.exec(markdown)?.groups?.title?.trim();
	const text = title === undefined ? markdown : markdown.replace(TITLE, "");
	const intro: string[] = [];
	const sections: { id: string; label: string; lines: string[] }[] = [];
	const definitions: string[] = [];
	let inCode = false;
	for (const line of text.split("\n")) {
		if (FENCE.test(line)) {
			inCode = !inCode;
		}
		const heading = inCode ? undefined : SECTION.exec(line)?.groups?.label;
		if (heading !== undefined) {
			const label = plainText(heading);
			const id = headingId(label);
			const repeats = sections.filter((section) => section.label === label).length;
			sections.push({ id: repeats === 0 ? id : `${id}-${repeats + 1}`, label, lines: [] });
		} else if (!inCode && LINK_DEFINITION.test(line)) {
			definitions.push(line);
		} else {
			(sections.at(-1)?.lines ?? intro).push(line);
		}
	}
	const whole = (lines: string[]) =>
		[...lines, ...(definitions.length > 0 ? ["", ...definitions] : [])].join("\n").trim();
	return {
		title,
		intro: whole(intro),
		sections: sections.map(({ id, label, lines }) => ({ id, label, markdown: whole(lines) })),
		facts: factsOf(
			text,
			sections.find(({ label }) => RESPONSIBLE.test(label))?.lines.join("\n") ?? "",
		),
	};
}

function factsOf(text: string, responsible: string): DocumentFacts {
	const updated = UPDATED.exec(text)?.groups?.date;
	const day = updated !== undefined && ISO_DATE.test(updated) ? asDate(updated) : undefined;
	const name = ADDRESS.exec(responsible)?.groups?.name;
	return {
		updated: day === undefined ? updated : formatCalendarDate(day),
		responsible: name === undefined ? undefined : plainText(name),
		contact: EMAIL.exec(responsible)?.[0],
	};
}

/** The text without a line that holds only the date, for a page that shows the date among the facts. */
export function withoutDate(text: string): string {
	return text
		.split("\n")
		.filter(
			(line) => line.replace(UPDATED, "").replaceAll(/[\W_]/gu, "") !== "" || !UPDATED.test(line),
		)
		.join("\n")
		.trim();
}

/** The fragment of a heading, made from the words that the reader sees. */
function headingId(text: string): string {
	return text
		.toLowerCase()
		.replaceAll(/[^\p{L}\p{N}]+/gu, "-")
		.replaceAll(/^-|-$/gu, "");
}

/** Text without the marks of links, emphasis and code. */
function plainText(markdown: string): string {
	return markdown.replaceAll(/\[(?<text>[^\]]*)\]\([^)]*\)/gu, "$<text>").replaceAll(/[*_`]/gu, "");
}
