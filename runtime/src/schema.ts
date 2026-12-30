import { z } from "zod";
import type { Runtime } from "#src/contract/boundary.ts";
import type { Answer, Query, Quote, Read, Reason } from "#src/contract/review.ts";

export const id = z
	.string()
	.min(1)
	.max(512)
	.regex(/^[^\p{Cc}]+$/u);
const text = z.string().min(1).max(65_536);
// RuntimeProtocol measures Java strings in UTF-16 units. Preserve the original quotation.
const resultText = (limit: number) =>
	z
		.string()
		.min(1)
		.max(limit)
		.refine((s) => s.trim() !== "" && !s.includes("\0") && s.isWellFormed());
const detail = resultText(4096);
const summary = resultText(160);
const statement = resultText(4000);
const natural = z.int().nonnegative();
const line = z.int().positive();
const scope = z.enum([
	"record",
	"discussion",
	"decisions",
	"issues",
	"commits",
	"change",
	"repository",
	"tests",
	"document",
	"answer",
]);
const ref = z.strictObject({ id, digest: id });
export const pin = z.strictObject({
	work: id,
	revision: id,
	asOf: z.iso.datetime(),
	manifest: ref,
});
export const version = ref.extend({ workflow: id, digest: z.string().regex(/^[a-f0-9]{64}$/u) });
export const target = z.strictObject({
	id,
	practice: z.strictObject({
		key: id,
		version: id,
		name: id,
		text,
		required: scope.array(),
		extensions: id.array().max(64).optional(),
	}),
	about: z.union([
		z.strictObject({ kind: z.literal("work") }),
		z.strictObject({ kind: z.literal("person"), id, role: id }),
	]),
	thread: id.optional(),
});
const base = z.strictObject({
	run: id,
	review: id,
	version,
	dependencies: z.array(version).max(32),
	roles: ref,
	budget: id,
	pin,
	targets: z
		.tuple([target], target)
		.refine((xs) => xs.length <= 512 && new Set(xs.map((x) => x.id)).size === xs.length),
});
export const start = z
	.discriminatedUnion("mode", [
		base.extend({ mode: z.literal("official") }),
		base.extend({
			mode: z.literal("trial"),
			session: id.optional(),
			trial: z.union([
				z.strictObject({ mode: z.literal("full"), pin, version, caseId: id.optional() }),
				z.strictObject({
					mode: z.literal("probe"),
					pin,
					version,
					source: z.string().min(1).max(1_048_576),
					roles: z.array(id),
					nodes: z.array(id),
				}),
				z.strictObject({
					mode: z.enum(["step", "from", "fault"]),
					version,
					sourceRun: id,
					path: id,
					originalOutput: ref,
				}),
			]),
		}),
	])
	.refine(
		(x) =>
			x.mode === "official" ||
			(equal(x.trial.version, x.version) && (!("pin" in x.trial) || equal(x.trial.pin, x.pin))),
	) satisfies z.ZodType<Runtime["start"]["request"]>;
export type Start = z.infer<typeof start>;
export const reason = z.enum([
	"INELIGIBLE",
	"WITHHELD",
	"SUPERSEDED",
	"STOPPED",
	"WAIT_EXPIRED",
	"UNAVAILABLE",
	"UNSUPPORTED",
	"ERASED",
	"EXPIRED",
	"INCOMPLETE",
	"MODEL_UNBOUND",
	"BUDGET_REACHED",
	"TIME_LIMIT",
	"ANSWER_TOO_LONG",
	"INVALID_ANSWER",
	"PROVIDER_FAILED",
	"UNCERTAIN",
	"RESOURCE_LIMIT",
	"WORKFLOW_FAILED",
	"NO_RESULT",
	"DUPLICATE_RESULT",
	"BAD_TARGET",
	"BAD_QUOTE",
	"UNPROVEN_ABSENCE",
	"CONTRADICTION",
]) satisfies z.ZodType<Reason>;
const path = id.refine(
	(s) => !s.startsWith("/") && !s.includes("\\") && !s.split("/").includes(".."),
);
const glob = path.optional();
const cursor = id.optional();
export const query = z.discriminatedUnion("op", [
	z.strictObject({ op: z.literal("source"), scope, cursor }),
	z.strictObject({ op: z.literal("list"), root: z.union([z.literal(""), path]), glob, cursor }),
	z.strictObject({
		op: z.literal("search"),
		scope,
		mode: z.enum(["literal", "regex", "issueReference"]),
		pattern: id,
		glob,
		cursor,
	}),
	z
		.strictObject({ op: z.literal("range"), path, from: line, to: line, cursor })
		.refine((x) => x.from <= x.to && x.to - x.from < 2000),
	z.strictObject({ op: z.literal("diff"), base: id, glob, cursor }),
	z.strictObject({ op: z.literal("history"), path, cursor }),
	z.strictObject({ op: z.literal("references"), symbol: id, index: id, cursor }),
]) satisfies z.ZodType<Query>;
const omission = z.strictObject({ source: id.optional(), reason });
const receipt = z.strictObject({
	id,
	pin,
	scope,
	query,
	scanned: natural,
	total: natural.nullable(),
	matches: natural,
});
const complete = receipt.extend({ status: z.literal("complete"), omitted: z.tuple([]) });
const span = z.strictObject({ source: id, revision: id, from: line, to: line });
export const quote = span
	.extend({ quote: detail })
	.refine((x) => x.from <= x.to && x.quote.trim().length > 0);
const page = span.extend({
	id,
	path: z.string().max(4096),
	text: z.string(),
	plain: z.string(),
	receipt: id,
	author: id.optional(),
});
export const read = z
	.strictObject({
		receipt: z.union([
			complete,
			receipt.extend({
				status: z.enum(["partial", "unavailable", "withheld", "unsupported"]),
				omitted: z.tuple([omission], omission),
				cursor,
			}),
		]),
		pages: z.array(page),
	})
	.refine(
		(x) =>
			x.pages.every((p) => p.from <= p.to && p.receipt === x.receipt.id) &&
			(["complete", "partial"].includes(x.receipt.status) || x.pages.length === 0),
	) satisfies z.ZodType<Read>;

const fields = { statement, quotes: z.tuple([quote], quote) };
export const observed = z.strictObject({ ...fields, kind: z.literal("observed") });
const missing = z.strictObject({
	...fields,
	kind: z.literal("missing"),
	expected: detail,
	scope,
	search: complete,
});
const claim = z.union([observed, missing]);
const evidence = z.tuple([claim], claim);
export const problemSeverity = z.enum(["TRIVIAL", "MINOR", "MAJOR", "CRITICAL"]);
const severity = {
	statement: summary,
	severity: problemSeverity,
	why: statement.optional(),
};
const problem = z.union([
	observed.extend(severity),
	missing.extend({ ...severity, quotes: z.array(quote) }),
]);
export const answer = z.discriminatedUnion("kind", [
	z.strictObject({ kind: z.literal("unchecked"), reason }),
	z.strictObject({ kind: z.literal("partial"), missing: z.tuple([omission], omission) }),
	z.strictObject({ kind: z.literal("checked"), reason: detail, evidence }),
	z.strictObject({
		kind: z.literal("result"),
		judgment: z
			.discriminatedUnion("outcome", [
				z.strictObject({ outcome: z.literal("MET"), summary, evidence, example: quote.optional() }),
				z.strictObject({
					outcome: z.literal("NOT_MET"),
					summary,
					problems: z.tuple([problem], problem),
				}),
				z.strictObject({ outcome: z.literal("DOES_NOT_APPLY"), summary, evidence }),
				z.strictObject({
					outcome: z.literal("COULD_NOT_DETERMINE"),
					summary,
					evidence,
					question: detail,
					settledBy: detail,
				}),
			])
			.refine((j) => {
				const claims = "problems" in j ? j.problems : j.evidence;
				return claims.map((c) => c.statement.trim()).join("\n").length <= 10_000;
			}),
	}),
]);
export function equal(a: unknown, b: unknown) {
	return JSON.stringify(a) === JSON.stringify(b);
}

export function verifyQuotes(quotes: readonly Quote[], reads: readonly Read[]) {
	return quotes.every((q) =>
		reads.some((r) =>
			r.pages.some((p) => {
				if (p.source !== q.source || p.revision !== q.revision || q.from < p.from || q.to > p.to) {
					return false;
				}
				const lines = p.text.split(/\r?\n/u).slice(q.from - p.from, q.to - p.from + 1);
				const original = lines.map((s) => s.trimStart()).join("\n");
				const needle = q.quote
					.split(/\r?\n/u)
					.map((s) => s.trimStart())
					.join("\n");
				return (
					lines.length === q.to - q.from + 1 &&
					needle.split("\n").length === lines.length &&
					original.includes(needle) &&
					original.indexOf(needle) === original.lastIndexOf(needle)
				);
			}),
		),
	);
}

function correlated(value: unknown): value is Answer {
	const a = answer.parse(value);
	if (a.kind === "unchecked" || a.kind === "partial") {
		return true;
	}
	const j = a.kind === "checked" ? a : a.judgment;
	const claims = "problems" in j ? j.problems : j.evidence;
	return claims.every((c) => c.kind === "observed" || c.scope === c.search.scope);
}
export function parseAnswer(value: unknown) {
	if (!correlated(value)) {
		throw new Error("UNPROVEN_ABSENCE");
	}
	return value;
}
export function checked(value: unknown, reads: readonly Read[]): Answer {
	const parsed = answer.safeParse(value);
	if (!parsed.success) {
		return { kind: "unchecked", reason: "INVALID_ANSWER" };
	}
	const a = parsed.data;
	if (a.kind === "unchecked" || a.kind === "partial") {
		return a;
	}
	const j = a.kind === "checked" ? a : a.judgment;
	const claims = "problems" in j ? j.problems : j.evidence;
	for (const c of claims) {
		if (c.kind === "missing" && !proven(c, reads)) {
			return { kind: "unchecked", reason: "UNPROVEN_ABSENCE" };
		}
		if (!verifyQuotes(c.quotes, reads)) {
			return { kind: "unchecked", reason: "BAD_QUOTE" };
		}
	}
	if ("example" in j && j.example && !verifyQuotes([j.example], reads)) {
		return { kind: "unchecked", reason: "BAD_QUOTE" };
	}
	return parseAnswer(a);
}

const branch = z.union([
	z.strictObject({ id, ok: z.literal(true), value: z.unknown() }),
	z.strictObject({ id, ok: z.literal(false), reason }),
]);
export function answers(ids: string[], output: unknown, reads: readonly Read[] = []): Answer[] {
	const rows = new Map<string, unknown[]>();
	if (Array.isArray(output)) {
		for (const item of output) {
			const key = z.object({ id }).safeParse(item);
			if (key.success) {
				const k = key.data.id;
				rows.set(k, [...(rows.get(k) ?? []), item]);
			}
		}
	}
	return ids.map((key): Answer => {
		const found = rows.get(key);
		if (!found) {
			return { kind: "unchecked", reason: "NO_RESULT" };
		}
		if (found.length > 1) {
			return { kind: "unchecked", reason: "DUPLICATE_RESULT" };
		}
		const b = branch.safeParse(found[0]);
		if (!b.success) {
			return { kind: "unchecked", reason: "INVALID_ANSWER" };
		}
		return b.data.ok ? checked(b.data.value, reads) : { kind: "unchecked", reason: b.data.reason };
	});
}

export function admission(
	mode: "official" | "trial",
	review: string,
	run: string,
	targetId: string,
): z.ZodType {
	if (mode === "trial") {
		return z.strictObject({ kind: z.literal("trial"), report: ref });
	}
	const result = z
		.object({
			review: z.literal(review),
			run: z.literal(run),
			target: z.literal(targetId),
			kind: z.enum(["checked", "partial", "result", "unchecked"]),
			id: id.optional(),
			readers: z.never().optional(),
		})
		.refine((value) => (value.kind === "result") === (value.id !== undefined));
	return z.strictObject({ kind: z.literal("official"), closure: result });
}

function proven(
	c: Pick<z.infer<typeof missing>, "scope" | "expected" | "search">,
	reads: readonly Read[],
) {
	const q = c.search.query;
	return (
		c.scope === c.search.scope &&
		c.search.matches === 0 &&
		q.op === "search" &&
		q.scope === c.scope &&
		(q.mode === "literal" ||
			(q.mode === "issueReference" && q.scope === "record" && c.expected === "issue reference")) &&
		q.pattern === c.expected &&
		q.glob === undefined &&
		q.cursor === undefined &&
		reads.some((r) => r.receipt.status === "complete" && equal(c.search, complete.parse(r.receipt)))
	);
}
