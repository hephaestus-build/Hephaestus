import { z } from "zod";
import type { RunDetail } from "@/api/types.gen";
import type { Outcome } from "./outcome-defs";

const span = z.object({
	source: z.string(),
	revision: z.string(),
	from: z.int().nonnegative(),
	to: z.int().nonnegative(),
});
const query = z.discriminatedUnion("op", [
	z.object({ op: z.literal("source"), scope: z.string(), cursor: z.string().optional() }),
	z.object({
		op: z.literal("search"),
		mode: z.string().optional(),
		cursor: z.string().optional(),
		pattern: z.string(),
		glob: z.string().optional(),
		scope: z.string(),
	}),
	z.object({ op: z.literal("range"), path: z.string(), from: z.int(), to: z.int() }),
	z.object({ op: z.literal("history"), path: z.string() }),
	z.object({ op: z.literal("references"), symbol: z.string() }),
	z.object({ op: z.literal("list"), root: z.string() }),
	z.object({ op: z.literal("diff"), base: z.string() }),
]);
const omissions = z
	.array(z.object({ source: z.string().optional(), reason: z.string() }))
	.optional();
const report = z.object({
	target: z.string().optional(),
	run: z.string().optional(),
	coverage: z.array(
		z.object({
			receipts: z.array(
				z.object({
					id: z.string(),
					query,
					status: z.enum(["complete", "partial", "unavailable", "withheld", "unsupported"]),
					matches: z.int().nonnegative(),
				}),
			),
			read: z.array(span),
		}),
	),
});
export function readCoverage(value: string, run: string, target: string) {
	let decoded: unknown;
	try {
		decoded = JSON.parse(value);
	} catch {
		return;
	}
	const result = report.safeParse(decoded);
	if (!result.success) {
		return;
	}
	// The evidence endpoint scopes the read by path. Check both IDs if the report repeats either.
	const { data } = result;
	if (
		(data.run !== undefined || data.target !== undefined) &&
		(data.run !== run || data.target !== target)
	) {
		return;
	}
	return data.coverage;
}
export function sourceName(path: string) {
	if (path === "item/record.json") {
		return "Pull request details";
	}
	if (path === "item/description.md") {
		return "Description";
	}
	return path;
}
const sourceLabels = new Map([
	["record", "Pull request details"],
	["change", "Changed files"],
	["issues", "Closing issues"],
	["discussion", "Discussion"],
	["repository", "Repository"],
]);
export function questionText(item: z.infer<typeof query>) {
	switch (item.op) {
		case "search": {
			if (item.mode === "issueReference" && item.scope === "record") {
				return "Search for an issue reference in the title, description and source branch";
			}
			return `Search for “${item.pattern}” in ${item.glob ?? item.scope}`;
		}
		case "range": {
			return `Read ${item.path} · Lines ${item.from}–${item.to}`;
		}
		case "source": {
			return sourceLabels.get(item.scope) ?? `Read ${item.scope}`;
		}
		case "references": {
			return `Find uses of ${item.symbol}`;
		}
		case "history": {
			return `Read the history of ${item.path}`;
		}
		case "list": {
			return `List files in ${item.root}`;
		}
		case "diff": {
			return `Read changes since ${item.base}`;
		}
	}
}

const page = span.extend({ path: z.string(), text: z.string() });
const read = z.object({
	omitted: omissions,
	query,
	matches: z.int().nonnegative().optional(),
	status: z.enum(["complete", "partial", "unavailable", "withheld", "unsupported"]),
	pages: z.array(page),
});
export type Read = z.infer<typeof read>;
// A stored step can hold only the receipt of a read, or only the refusals of an answer.
const detail = z.discriminatedUnion("kind", [
	z.object({
		kind: z.literal("read"),
		input: query,
		output: z.object({
			receipt: read.omit({ pages: true }).extend({
				scanned: z.int().nonnegative().optional(),
				total: z.int().nonnegative().nullish(),
				cursor: z.string().optional(),
			}),
			pages: z.array(page).optional(),
		}),
	}),
	z.object({
		kind: z.literal("agent"),
		prompt: z.string().optional(),
		rejections: z
			.array(z.object({ attempt: z.int(), reason: z.string(), field: z.string().optional() }))
			.optional(),
		turns: z
			.array(
				z.object({
					instructions: z.string(),
					answer: z.string().optional(),
					rejected: z.object({ reason: z.string(), field: z.string().optional() }).optional(),
					read: query.optional(),
				}),
			)
			.optional(),
		input: z.object({ evidence: z.array(read) }).optional(),
		output: z.unknown().optional(),
	}),
]);
const claim = z.object({
	quotes: z.array(span.extend({ quote: z.string() })),
	search: read.pick({ query: true, status: true, matches: true }).optional(),
});
const judgment = z.object({
	kind: z.literal("check"),
	judgment: z.object({
		summary: z.string(),
		outcome: z.string(),
		evidence: z.array(claim).optional(),
		problems: z.array(claim).optional(),
	}),
});
/** A source can take several reads. Its last read says whether the whole source was read. */
function joinReads(reads: Read[]) {
	const joined: Read[] = [];
	for (const item of reads) {
		const previous = joined.at(-1);
		if (
			previous?.query.op !== "source" ||
			item.query.op !== "source" ||
			item.query.cursor === undefined ||
			previous.query.scope !== item.query.scope
		) {
			joined.push(item);
			continue;
		}
		const omitted = [
			...(previous.omitted ?? []).filter((gap) => gap.source !== undefined),
			...(item.omitted ?? []),
		];
		joined[joined.length - 1] = {
			...item,
			query: previous.query,
			status: item.status === "complete" && omitted.length > 0 ? "partial" : item.status,
			omitted,
			pages: [...previous.pages, ...item.pages],
		};
	}
	return joined;
}

export function stepRecord(value: string) {
	let decoded: unknown;
	try {
		decoded = JSON.parse(value);
	} catch {
		return { kind: "log", text: value } as const;
	}
	const packet = detail.safeParse(decoded).data;
	if (!packet) {
		return;
	}
	if (packet.kind === "read") {
		return { kind: "read", ...packet.output } as const;
	}
	const answer = judgment.safeParse(packet.output).data?.judgment;
	const evidence = packet.input?.evidence ?? [];
	const pages = evidence.flatMap((part) =>
		part.pages.map((item) => ({
			...item,
			diff: part.query.op === "source" && part.query.scope === "change",
		})),
	);
	const claims = answer?.evidence ?? answer?.problems ?? [];
	const quotes = claims
		.flatMap((item) => item.quotes)
		.flatMap((q) => {
			const match = pages.find(
				(item) =>
					item.source === q.source &&
					item.revision === q.revision &&
					item.from <= q.from &&
					item.to >= q.to,
			);
			return [{ ...q, path: match?.path, diff: match?.diff }];
		});
	return {
		kind: "agent",
		complete: packet.input !== undefined,
		reads: joinReads(evidence).map((entry) => {
			if (
				entry.query.op !== "search" ||
				entry.query.cursor !== undefined ||
				entry.matches !== undefined
			) {
				return entry;
			}
			const proof = claims.find(
				({ search }) =>
					search?.status === "complete" &&
					JSON.stringify(search.query) === JSON.stringify(entry.query),
			)?.search;
			return { ...entry, matches: proof?.matches };
		}),
		prompt: packet.prompt,
		turns: packet.turns,
		rejections: packet.rejections ?? [],
		quotes,
		answer,
		output: packet.output,
	} as const;
}

export function blockedBy(info: RunDetail | undefined, lastRead: boolean) {
	if (info?.state !== "available") {
		return;
	}
	const { failure } = info;
	if (failure?.field === "query") {
		return "The answer contained an invalid read request.";
	}
	if (failure?.answer !== undefined) {
		const specific = answerProblem(failure.answer, failure.field);
		if (specific != null) {
			return specific;
		}
	}
	if (info.value === undefined || !lastRead) {
		return;
	}
	const record = stepRecord(info.value);
	if (record?.kind !== "read") {
		return;
	}
	const last = record.receipt;
	if (last.query.op !== "source" || last.status === "complete" || last.status === "withheld") {
		return;
	}
	const { scope } = last.query;
	if (scope === "issues" && last.status === "unsupported") {
		return "Closing issues can’t be read yet.";
	}
	if (scope === "commits") {
		return "The commits could not be read.";
	}
	if (scope === "discussion") {
		return "The discussion could not be read in full.";
	}
	if (scope === "repository") {
		return "The repository could not be read in full.";
	}
	return null;
}

function answerProblem(text: string, field?: string) {
	let raw: unknown;
	try {
		raw = JSON.parse(text);
	} catch {
		return;
	}
	const result = z
		.object({
			judgment: z.unknown().optional(),
			outcome: z.string().optional(),
			checks: z.array(z.object({ severity: z.unknown().optional() })).optional(),
		})
		.safeParse(raw).data;
	if (typeof result?.judgment === "string") {
		return "The answer gave the judgment as text instead of an object.";
	}
	const index =
		field === undefined
			? undefined
			: /^checks\.(?<index>\d+)\.severity$/u.exec(field)?.groups?.index;
	if (result?.outcome === "NOT_MET" && index !== undefined) {
		const check = result.checks?.[Number(index)];
		if (check && check.severity === undefined) {
			return "The answer had no severity.";
		}
	}
	return null;
}

const reasons = new Map([
	["INELIGIBLE", "The work did not qualify for this check."],
	["WITHHELD", "The information was withheld."],
	["SUPERSEDED", "Newer work replaced this check."],
	["UNSUPPORTED", "This source does not support the request."],
	["UNCERTAIN", "The provider could not confirm what happened."],
	["NO_RESULT", "The check ended without a result."],
	["DUPLICATE_RESULT", "The check returned more than one result."],
	["BAD_TARGET", "The answer referred to a different practice or item."],
	["CONTRADICTION", "The answer contradicted the evidence."],
	["TIME_LIMIT", "The time limit was reached."],
	["BUDGET_REACHED", "The budget limit was reached."],
	["WAIT_EXPIRED", "The wait ended before a reply arrived."],
	["BAD_QUOTE", "The quoted text did not match the source."],
	["WORKFLOW_FAILED", "The workflow could not finish this step."],
	["TOO_LONG", "The answer exceeded its length limit."],
	["INVALID_FIELD", "A field in the answer did not meet the requirements."],
	["INVALID_JSON", "The answer could not be read as JSON."],
	["INVALID_READ", "The read request was invalid."],
	["ANSWER_TOO_LONG", "The answer exceeded its length limit."],
	["UNAVAILABLE", "The source was unavailable."],
	["INCOMPLETE", "The read was incomplete."],
	["STOPPED", "The run was stopped."],
	["PROVIDER_FAILED", "The model provider could not complete the request."],
	["INVALID_ANSWER", "The answer did not meet the requirements."],
	["MODEL_UNBOUND", "The workflow needs a model."],
	["RESOURCE_LIMIT", "The workflow reached a resource limit."],
	["UNPROVEN_ABSENCE", "The search did not establish that the item was missing."],
	["EXPIRED", "The evidence expired."],
	["ERASED", "The evidence was removed."],
]);
export function runReason(reason: string | null | undefined) {
	return reason == null ? undefined : (reasons.get(reason) ?? "The reason is unavailable.");
}
/** A stored refusal holds a code, or the sentence that the model received. */
export function refusalReason(reason: string) {
	return reasons.get(reason) ?? reason;
}
export function outcome(value: string | null | undefined): Outcome | undefined {
	if (
		value === "MET" ||
		value === "NOT_MET" ||
		value === "COULD_NOT_DETERMINE" ||
		value === "DOES_NOT_APPLY"
	) {
		return value;
	}
	return undefined;
}
