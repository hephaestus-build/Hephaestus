/**
 * Issue references as they appear in text: `#12`, `closes #12`, an issue number opening a branch
 * segment. These find syntax, not intent — a template, an example or an unrelated branch number
 * matches too, and a script reports them as candidates for the review to read in context.
 */

import { fromMarkdown } from "mdast-util-from-markdown";
import { gfmStrikethroughFromMarkdown } from "mdast-util-gfm-strikethrough";
import { gfmStrikethrough } from "micromark-extension-gfm-strikethrough";

/**
 * `#N`. The trailing boundary rejects what looks like a reference but is not: a hex colour
 * (`#1a2b`), a piece (`#42px`), a version (`#1.2`). A sentence period after the number is still a
 * reference.
 */
const NUMBER_REF = /#(?<number>\d+)(?![\w]|\.[0-9])/gu;

const LOCAL_REF = new RegExp(String.raw`(?<![\w/.-])${NUMBER_REF.source}`, "gu");
const BRANCH_REF = /(?:^|\/)(?<number>\d{1,7})-/gu;

// Providers do not link issue references inside hidden HTML comments.
const HTML_COMMENT = /<!--[\s\S]*?-->/gu;

function matched(pattern: RegExp, text: string): number[] {
	const found = new Set<number>();
	for (const match of text.matchAll(pattern)) {
		const value = Number(match.groups?.number);
		if (Number.isSafeInteger(value) && value > 0) {
			found.add(value);
		}
	}
	return [...found];
}

// Raw Markdown comments remain in text; parsed prose separates them into nodes.
function numbers(pattern: RegExp, text: string): number[] {
	return matched(pattern, withoutHtmlComments(text));
}

// Retain a boundary so removed comments cannot join separate tokens.
export function withoutHtmlComments(text: string): string {
	let result = text;
	let previous;
	do {
		previous = result;
		result = result.replaceAll(HTML_COMMENT, " ");
	} while (result !== previous);
	return result;
}

// Exclude quotations, code, images, and withdrawn text from the author's own prose.
const SHOWN = new Set([
	"code",
	"inlineCode",
	"blockquote",
	"html",
	"image",
	"imageReference",
	"delete",
]);

interface MarkdownNode {
	type: string;
	value?: string;
	url?: string;
	children?: MarkdownNode[];
}

// Code and HTML must separate prose so adjacent words cannot form an invented phrase.
function runs(node: MarkdownNode): string[] {
	const found = [""];
	const walk = (parent: MarkdownNode) => {
		for (const child of parent.children ?? []) {
			if (SHOWN.has(child.type)) {
				found.push("");
			} else if (child.type === "text") {
				found[found.length - 1] += child.value ?? "";
			} else {
				walk(child);
			}
		}
	};
	walk(node);
	return found;
}

// Paragraph and heading boundaries must not create cross-boundary phrases.
function blocks(node: MarkdownNode): string[] {
	if (SHOWN.has(node.type)) {
		return [];
	}
	if (node.type === "paragraph" || node.type === "heading") {
		return runs(node);
	}
	return (node.children ?? []).flatMap(blocks);
}

function stated(pattern: RegExp, text: string): number[] {
	const tree = fromMarkdown(text, {
		extensions: [gfmStrikethrough()],
		mdastExtensions: [gfmStrikethroughFromMarkdown()],
	});
	return [...new Set(blocks(tree).flatMap((block) => matched(pattern, block)))];
}

export function closingReferences(text: string): number[] {
	return stated(
		new RegExp(
			String.raw`\b(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?)\b\s*:?\s*${LOCAL_REF.source}`,
			"giu",
		),
		text,
	);
}

export function relatedReferences(text: string): number[] {
	return stated(new RegExp(String.raw`\brelated\s+to\s*:?\s*${LOCAL_REF.source}`, "giu"), text);
}

export function branchIssueReferences(branch: string): number[] {
	return numbers(BRANCH_REF, branch);
}

interface Repository {
	repository_full_name: string;
	pr_url: string;
}

const QUALIFIED =
	/(?<![\w/.-])(?<closing>(?:close[sd]?|fix(?:e[sd])?|resolve[sd]?)\b\s*:?\s*)?(?:https?:\/\/(?<host>[^/\s?#]+)\/(?<path>[\w.-]+(?:\/[\w.-]+){0,31})\/(?:issues|work_items)\/|(?<short>[\w.-]+(?:\/[\w.-]+){1,31})#)(?<number>\d{1,10})(?![\w-]|\.\d)/giu;

// A name without its group might not be an issue reference, as in C#12.
const SHORT = /(?<![\w/.-])[\w.-]{1,200}#[1-9]\d{0,9}(?![\w-]|\.\d)/u;

function referenceText(node: MarkdownNode): string[] {
	if (node.type === "text") {
		return [node.value ?? ""];
	}
	if (node.type === "image" || node.type === "imageReference") {
		return [];
	}
	const target =
		node.type === "link" && node.url !== undefined && /^https?:\/\//iu.test(node.url)
			? [node.url]
			: [];
	return [...target, ...(node.children ?? []).flatMap(referenceText)];
}

interface IssueReferences {
	closing: number[];
	related: number[];
	mentioned: number[];
	urls: number[];
	elsewhere: { reference: string; closing: boolean }[];
	ambiguous?: string;
}

export function issueReferences(text: string, own: Repository): IssueReferences {
	const closing = closingReferences(text);
	const related = relatedReferences(text);
	const urls = new Set<number>();
	const mentioned = new Set(numbers(LOCAL_REF, text));
	const elsewhere = new Map<string, { reference: string; closing: boolean }>();
	const host = /^https?:\/\/(?<host>[^/\s?#]+)\//iu.exec(own.pr_url)?.groups?.host?.toLowerCase();
	// CommonMark treats a line that starts with an HTML comment as one block.
	const visible = withoutHtmlComments(text).replaceAll("<!--", " ");
	const parts =
		visible.includes("/") || visible.includes("#") ? referenceText(fromMarkdown(visible)) : [];
	const ambiguous = parts.find((part) => SHORT.test(part))?.match(SHORT)?.[0];
	for (const match of parts.flatMap((part) => [...part.matchAll(QUALIFIED)])) {
		const link = match.groups;
		if (!link) {
			continue;
		}
		const number = Number(link.number);
		if (number < 1 || number > 2_147_483_647) {
			continue;
		}
		const path = link.path?.replace(/\/-$/u, "") ?? link.short;
		if (path === undefined) {
			continue;
		}
		if (link.host !== undefined && link.host.toLowerCase() !== host) {
			continue;
		}
		if (
			path.length > 255 ||
			!path.includes("/") ||
			path.startsWith("./") ||
			path.startsWith("../")
		) {
			continue;
		}
		if (path.toLowerCase() === own.repository_full_name.toLowerCase()) {
			(link.host === undefined ? mentioned : urls).add(number);
			continue;
		}
		const reference = `${path}#${String(number)}`;
		const key = reference.toLowerCase();
		if (elsewhere.get(key)?.closing !== true) {
			elsewhere.set(key, { reference, closing: link.closing !== undefined });
		}
	}
	return {
		closing,
		related,
		mentioned: [...mentioned],
		urls: [...urls],
		elsewhere: [...elsewhere.values()],
		...(ambiguous === undefined ? {} : { ambiguous }),
	};
}
