/* oxlint-disable import/no-relative-parent-imports -- The compiled toolkit keeps the same relative module layout. */
import { isJsonObject } from "../lib/core/json.ts";
import { problem, PROBLEM_DESCRIPTION, result, RESULT_DESCRIPTION } from "../lib/result.ts";
import type { Json } from "../lib/workflow.ts";
import { answerShape } from "./answer-shape.ts";

const WORD = String.raw`[\p{L}\p{N}_]`;
const WHOLE_WORD_START = `(?<!${WORD})`;
const WHOLE_WORD_END = `(?!${WORD})`;

export function needsPlaceNames(kind: string) {
	return (
		kind === "design.board" ||
		kind === "team.board" ||
		kind === "docs.document" ||
		kind === "chat.thread" ||
		kind === "scm.issue"
	);
}

function escapePattern(value: string) {
	return value.replaceAll(/[.*+?^${}()|[\]\\]/gu, String.raw`\$&`);
}

interface Material {
	references: () => string[];
	rawText: () => Promise<string[]>;
}

/** A wording fault asks for one revision of an otherwise admissible answer. */
export async function placeNameFault(
	schema: Json,
	value: Json,
	material: Material,
): Promise<string | null> {
	const shape = answerShape(schema, value);
	const fields: { field: string; text: string }[] = [];
	const intervals: { first: number; last: number }[] = [];
	function placeRefs(item: Json) {
		if (Array.isArray(item)) {
			for (const entry of item as readonly Json[]) {
				placeRefs(entry);
			}
		} else if (isJsonObject(item)) {
			if (
				typeof item.path === "string" &&
				typeof item.quote === "string" &&
				typeof item.line === "number"
			) {
				intervals.push({
					first: item.line,
					last: typeof item.endLine === "number" ? item.endLine : item.line,
				});
			}
			for (const entry of Object.values(item)) {
				placeRefs(entry);
			}
		}
	}
	function problemFields(item: Json) {
		const parsed = problem.safeParse(item);
		if (parsed.success) {
			const { what, why, missing } = parsed.data;
			fields.push({ field: "what", text: what });
			if (why !== undefined) {
				fields.push({ field: "why", text: why });
			}
			if (missing !== undefined) {
				fields.push({ field: "missing", text: missing });
			}
		}
	}
	for (const { value: item } of shape.described(RESULT_DESCRIPTION)) {
		const parsed = result.safeParse(item);
		if (!parsed.success) {
			continue;
		}
		const checked = parsed.data;
		fields.push({ field: "reason", text: checked.reason });
		if (checked.outcome === "COULD_NOT_DETERMINE") {
			for (const { question } of checked.open) {
				fields.push({ field: "question", text: question });
			}
		}
	}
	for (const { value: item } of shape.described(PROBLEM_DESCRIPTION)) {
		problemFields(item);
	}
	if (fields.length === 0) {
		return null;
	}
	placeRefs(value);
	const filenames = [...new Set(material.references())]
		.filter((name) => name !== "")
		.toSorted((a, b) => b.length - a.length)
		.map(escapePattern);
	const paths =
		filenames.length === 0 ? "" : `|(?:${filenames.join("|")})(?::[0-9]+)?(?![./-]${WORD})`;
	const pattern = new RegExp(
		`${WHOLE_WORD_START}(?:(?<line>(?:line|Zeile)[ \\t]+[1-9][0-9]*)|L[1-9][0-9]*|[1-9][0-9]*\\|${paths})${WHOLE_WORD_END}`,
		"giu",
	);
	for (const { field, text } of fields) {
		for (const { 0: phrase, groups } of text.matchAll(pattern)) {
			if (groups?.line !== undefined) {
				const line = Number(groups.line.split(/[ \t]+/u).at(-1));
				if (!intervals.some(({ first, last }) => first <= line && line <= last)) {
					continue;
				}
			}
			const exact = new RegExp(
				`${WHOLE_WORD_START}${escapePattern(phrase)}${WHOLE_WORD_END}`,
				"iu",
			);
			const captured = await material.rawText();
			if (!captured.some((body) => exact.test(body))) {
				return `In \`${field}\`, name the place by its own words instead of ${phrase}.`;
			}
		}
	}
	return null;
}
