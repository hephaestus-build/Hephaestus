import { asDate, formatCalendarDate } from "@/lib/dates";

import type { LegalContentState } from "./legal";

export interface DocumentHeading {
	/** The fragment of the heading, which no other heading of the document has. */
	id: string;
	label: string;
}

export interface DocumentSection extends DocumentHeading {
	markdown: string;
	/** The headings inside the section. */
	headings: DocumentHeading[];
}

export interface DocumentOutline {
	/** The document's own title, when its first line is one. */
	title: string | undefined;
	/** The text above the first section, without the line of the date. */
	intro: string;
	/** The headings in the text above the first section. */
	introHeadings: DocumentHeading[];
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
const HEADING = /^(?<marks>#{1,6})\s+(?<label>.+?)\s*#*$/u;
/** `[name]: address` serves the whole document, so each part of it gets a copy. */
const LINK_DEFINITION = /^ {0,3}\[[^\]]+\]:\s*\S+/u;

const UPDATED =
	/^[\W_]*last updated:?[\W_]*(?=[\p{L}\p{N} ,./-]*\d)(?<date>[\p{L}\p{N}][\p{L}\p{N} ,./-]*[\p{L}\p{N}])/imu;
const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/u;
const RESPONSIBLE = /controller|responsib/iu;
/** A heading about whom to contact, with the text below it. */
const CONTACT = /^#{2,6}[^\n]*\bcontact\b[^\n]*\n(?<text>(?:(?!#)[^\n]*(?:\n|$))*)/imu;
/** The first line of an address, which Markdown breaks with two spaces or a backslash. */
const ADDRESS = /^(?<name>\S.*?)(?: {2,}|\\)$/mu;
const EMAIL = /[\w.+-]+@[\w-]+(?:\.[\w-]+)+/u;

/** What the page needs of an operator's Markdown to give it one title, its contents and its facts. */
export function documentOutline(markdown: string): DocumentOutline {
	const title = TITLE.exec(markdown)?.groups?.title?.trim();
	const text = title === undefined ? markdown : markdown.replace(TITLE, "");
	const intro: string[] = [];
	const introHeadings: DocumentHeading[] = [];
	const sections: (DocumentHeading & { lines: string[]; headings: DocumentHeading[] })[] = [];
	const ids = new Set<string>();
	const definitions: string[] = [];
	let inCode = false;
	for (const line of text.split("\n")) {
		if (FENCE.test(line)) {
			inCode = !inCode;
		}
		const { marks = "", label: words } = (inCode ? undefined : HEADING.exec(line)?.groups) ?? {};
		const heading = words === undefined ? undefined : headingOf(plainText(words), ids);
		if (heading !== undefined && marks.length <= 2) {
			sections.push({ ...heading, lines: [], headings: [] });
			continue;
		}
		if (!inCode && LINK_DEFINITION.test(line)) {
			definitions.push(line);
			continue;
		}
		const section = sections.at(-1);
		if (heading !== undefined) {
			(section?.headings ?? introHeadings).push(heading);
		}
		(section?.lines ?? intro).push(line);
	}
	const whole = (lines: string[]) =>
		[...lines, ...(definitions.length > 0 ? ["", ...definitions] : [])].join("\n").trim();
	return {
		title,
		intro: withoutDate(whole(intro)),
		introHeadings,
		sections: sections.map(({ lines, ...section }) => ({ ...section, markdown: whole(lines) })),
		facts: factsOf(
			text,
			sections.find(({ label }) => RESPONSIBLE.test(label))?.lines.join("\n") ?? "",
		),
	};
}

/** The outline of the text that the operator published, if there is one. */
export function publishedOutline(state: LegalContentState): DocumentOutline | undefined {
	return state.status === "ready" && state.content.source === "override"
		? documentOutline(state.content.markdown)
		: undefined;
}

function factsOf(text: string, responsible: string): DocumentFacts {
	const updated = UPDATED.exec(text)?.groups?.date;
	const day = updated !== undefined && ISO_DATE.test(updated) ? asDate(updated) : undefined;
	const name = ADDRESS.exec(responsible)?.groups?.name;
	return {
		updated: day === undefined ? updated : formatCalendarDate(day),
		responsible: name === undefined ? undefined : plainText(name),
		// An organization can have a general address and one for questions about the notice.
		contact: EMAIL.exec(`${CONTACT.exec(text)?.groups?.text ?? ""}\n${responsible}`)?.[0],
	};
}

/** The text without a line that holds only the date, which the page shows below the title. */
function withoutDate(text: string): string {
	return text
		.split("\n")
		.filter(
			(line) => line.replace(UPDATED, "").replaceAll(/[\W_]/gu, "") !== "" || !UPDATED.test(line),
		)
		.join("\n")
		.trim();
}

/** The heading with its fragment, made from the words that the reader sees. A repeated one gets a number. */
function headingOf(label: string, ids: Set<string>): DocumentHeading {
	const words =
		label
			.toLowerCase()
			.replaceAll(/[^\p{L}\p{N}]+/gu, "-")
			.replaceAll(/^-|-$/gu, "") || "section";
	let id = words;
	for (let count = 2; ids.has(id); count += 1) {
		id = `${words}-${count}`;
	}
	ids.add(id);
	return { id, label };
}

/** Text without the marks of links, emphasis and code. An underscore inside a word is no mark. */
export function plainText(markdown: string): string {
	return markdown
		.replaceAll(/\[(?<text>[^\]]*)\]\([^)]*\)/gu, "$<text>")
		.replaceAll(/[*`]|(?<![\p{L}\p{N}])_+|_+(?![\p{L}\p{N}])/gu, "");
}
