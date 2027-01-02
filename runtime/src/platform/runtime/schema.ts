import { compile } from "@earendil-works/pi-schema";
import { z } from "zod";
import { readNames } from "#src/context/queries/reads.ts";
import type { Runtime } from "#src/reviews/workflows/contract/boundary.ts";
import {
	itemKinds,
	partRoles,
	type ItemEvent,
	type ItemKind,
	type SubjectType,
} from "#src/reviews/workflows/contract/items.ts";
import type { Answer, Query, Quote, Read, Reason } from "#src/reviews/workflows/contract/review.ts";
import {
	readSchemas,
	readResults,
	type ReadName,
	type ReadResult,
	partFacts,
	type PartFacts,
} from "#src/reviews/workflows/contract/work.ts";

export const id = z
	.string()
	.min(1)
	.max(512)
	.regex(/^[^\p{Cc}]+$/u);
/** The tables hold a key of this many bytes. Two unique indexes contain it, and PostgreSQL limits their rows. */
export const keyBytes = 1024;
export const fitsKey = (key: string) => new TextEncoder().encode(key).length <= keyBytes;
const partKey = z
	.string()
	.min(1)
	.regex(/^[^\p{Cc}]+$/u)
	.refine(fitsKey);
// A part type, a slash and the key of the part.
const subjectId = z
	.string()
	.min(1)
	.max(keyBytes + 64)
	.regex(/^[^\p{Cc}]+$/u);
const text = z.string().min(1).max(65_536);
// RuntimeProtocol measures Java strings in UTF-16 units. Preserve the original quotation.
const checkText = (limit: number) =>
	z
		.string()
		.min(1)
		.max(limit)
		.refine((s) => s.trim() !== "" && !s.includes("\0") && s.isWellFormed());
const detail = checkText(4096);
// The summary columns of a check and of a finding hold 255 characters.
const summary = checkText(255);
const statement = checkText(4000);
const natural = z.int().nonnegative();
const line = z.int().positive();
const scope = id.refine((value) => value.trim() !== "");
const ref = z.strictObject({ id, digest: id });
export const pin = z.strictObject({
	work: id,
	revision: id,
	asOf: z.iso.datetime(),
	manifest: ref,
});
export const version = ref.extend({ workflow: id, digest: z.string().regex(/^[a-f0-9]{64}$/u) });
const span = z.strictObject({ source: id, revision: id, from: line, to: line });
// The model writes an answer. An answer drops fields that it does not know.
export const quote = z
	.object({ ...span.shape, quote: detail })
	.refine((x) => x.from <= x.to && x.quote.trim().length > 0);
export const problemSeverity = z.enum(["TRIVIAL", "MINOR", "MAJOR", "CRITICAL"]);
export const target = z.strictObject({
	id,
	practice: z.strictObject({
		key: id,
		version: id,
		name: id,
		text,
		whatCountsHere: z.string().max(65_536),
		required: scope.array(),
		extensions: id.array().max(64).optional(),
	}),
	about: z.union([
		z.strictObject({ kind: z.literal("work") }),
		z.strictObject({ kind: z.literal("account"), id, role: id }),
	]),
	problems: z.array(
		z.strictObject({
			id,
			state: z.enum(["open", "repaired", "withdrawn"]),
			statement,
			severity: problemSeverity,
			firstSeen: id,
			lastSeen: id,
			quotes: z.array(quote),
		}),
	),
	earlier: z.strictObject({ run: id, target: id, revision: id, problems: z.array(id) }).optional(),
});
const isKind = (name: string): name is ItemKind => name in itemKinds;
const kinds = Object.keys(itemKinds).filter(isKind);
const parts = kinds.flatMap((kind): readonly SubjectType[] => itemKinds[kind].parts);
const events = kinds.flatMap((kind): readonly ItemEvent[] => itemKinds[kind].events);
export const subjectType = z.enum(parts);
export const partType = z.enum([...parts, "field", "event"]);
/** The name of an option is also a key of its table. */
const optionKey = z
	.string()
	.regex(/^[a-z][a-z0-9_]*$/u)
	.max(64);
const key = z
	.string()
	.regex(/^[a-z0-9]+(?:-[a-z0-9]+)*$/u)
	.max(64);
const interpretation = z.enum(["NOT_MET", "PARTLY_MET", "MET"]);
const name = z
	.string()
	.regex(/^[a-z][a-z0-9_]*$/u)
	.max(64);
const option = z.strictObject({
	key: optionKey,
	label: z.string().trim().min(1).max(120),
	description: text,
	example: text.optional(),
	interpretation: interpretation.optional(),
});
const asked = {
	key,
	question: text,
	appliesWhen: text.optional(),
	instructions: text,
	subject: subjectType.optional(),
	requirement: name.optional(),
	responsible: z.strictObject({ scope: z.enum(["SUBJECT", "ITEM"]), role: name }).optional(),
};
const options = z
	.tuple([option], option)
	.refine((all) => all.length <= 20 && new Set(all.map((one) => one.key)).size === all.length);
const choice = {
	...asked,
	form: z.enum(["DECISION", "RUBRIC", "CATEGORY"]),
	expectation: text.optional(),
	options,
};
const fixed = { met: "MET", not_met: "NOT_MET" } as const;
/**
 * Each answer says how it stands to the expectation, or there is none. `met` and `not_met` always mean what they say, and
 * a decision has exactly these two. The levels of a rubric go from the lowest to the highest, so their interpretation
 * never falls.
 */
function fitting(one: {
	form: string;
	expectation?: string | undefined;
	options: z.infer<typeof options>;
}) {
	const levels = one.options.map((each) =>
		each.interpretation === undefined ? -1 : interpretation.options.indexOf(each.interpretation),
	);
	return (
		levels.every((level) => level < 0 === (one.expectation === undefined)) &&
		one.options.every(
			(each) =>
				(each.key !== "met" && each.key !== "not_met") || fixed[each.key] === each.interpretation,
		) &&
		(one.form !== "DECISION" ||
			(one.options.length === 2 && one.options.every((each) => each.key in fixed))) &&
		(one.form !== "RUBRIC" ||
			levels.every((level, i) => i === 0 || (levels[i - 1] ?? level) <= level))
	);
}
const measure = {
	...asked,
	form: z.literal("MEASUREMENT"),
	unit: z.string().trim().min(1).max(64),
};
export const source = z.union([
	z.strictObject({
		required: z.boolean(),
		partType: subjectType,
		extensions: z
			.array(z.string().regex(/^\.[a-z0-9]{1,16}$/u))
			.min(1)
			.max(32)
			.optional(),
	}),
	z.strictObject({ required: z.boolean(), relation: scope }),
]);
const unique = (all: readonly { key: string }[]) =>
	all.length <= 64 && new Set(all.map((one) => one.key)).size === all.length;
const declaredBasis = z.union([
	z.strictObject({ kind: z.literal("PRACTICE"), practice: key }),
	z
		.strictObject({
			kind: z.literal("PASSAGE"),
			item: z.string().regex(/^[1-9]\d{0,17}$/u),
			version: id,
			partType: partType.optional(),
			partKey: partKey.optional(),
			quote: text,
		})
		.refine((one) => one.partKey === undefined || one.partType !== undefined),
]);
const origin = {
	basis: z
		.tuple([declaredBasis], declaredBasis)
		.refine((all) => all.length <= 8)
		.optional(),
	learning: z
		.array(key)
		.max(8)
		.refine((all) => new Set(all).size === all.length)
		.optional(),
};
const justified = (one: { basis?: unknown; requirement?: string | undefined }) =>
	one.basis !== undefined || one.requirement !== undefined;
const unjustified =
	"Name the practice by whose right it asks, or the requirement that the work states.";
const declared = z.union([
	z
		.strictObject({ ...choice, ...origin })
		.refine(
			fitting,
			"Give each answer an interpretation that fits the expectation, or leave out both.",
		)
		.refine(justified, unjustified),
	z.strictObject({ ...measure, ...origin }).refine(justified, unjustified),
]);
const has = (all: readonly string[], one: string) => all.includes(one);
/** Everything that a question names exists on the kind of work that the Workflow reviews. */
function possible({ on, reads, criteria }: z.infer<typeof workflowShape>) {
	const kind = itemKinds[on.item];
	return (
		on.events.every((one) => has(kind.events, one)) &&
		reads.every((one) => !("partType" in one) || has(kind.parts, one.partType)) &&
		criteria.every(({ subject, responsible }) => {
			const own = subject === undefined ? [] : (partRoles[subject] ?? []);
			return (
				(subject === undefined || has(kind.parts, subject)) &&
				(responsible === undefined ||
					has(responsible.scope === "SUBJECT" ? own : kind.roles, responsible.role))
			);
		})
	);
}
const workflowShape = z.strictObject({
	name: id,
	on: z.strictObject({
		item: z.enum(kinds),
		events: z.array(z.enum(events)).refine((all) => new Set(all).size === all.length),
	}),
	reads: z.array(source).max(32),
	criteria: z.tuple([declared], declared).refine(unique),
});
/** A Workflow version without its method. */
export const workflowData = workflowShape.refine(
	possible,
	"This kind of work has no such part, role or event.",
);
const basis = z.array(
	z.union([
		z.strictObject({ kind: z.literal("PRACTICE"), name: text, text }),
		z.strictObject({ kind: z.literal("PASSAGE"), text }),
	]),
);
const assigned = z.union([
	z.strictObject({ ...choice, version: id, basis }).refine(fitting),
	z.strictObject({ ...measure, version: id, basis }),
]);
const findingKind = z.enum(["POSITIVE", "NEGATIVE"]);
/** What a run answers instead of targets. */
export const questions = z.strictObject({
	reads: z.array(source).max(32),
	criteria: z.tuple([assigned], assigned).refine(unique),
	earlier: z.array(
		z.strictObject({
			id,
			kind: findingKind,
			withdrawn: z.literal(true).optional(),
			partType: partType.optional(),
			partKey: partKey.optional(),
			statement,
			criteria: z.array(key),
		}),
	),
	corrections: z
		.array(
			z.strictObject({
				id,
				criterion: key,
				partType: subjectType.optional(),
				partKey: partKey.optional(),
				requirement: text.optional(),
				answer: text,
				reason: text,
				evidence: z.array(z.strictObject({ item: id, partType, partKey: partKey.optional() })),
			}),
		)
		.optional(),
});
export const checkSeverity = z.enum(["MINOR", "MAJOR", "CRITICAL"]);
const pair = { subject: subjectId, criterion: key };
const said = {
	...pair,
	because: text,
	searched: z.array(id).optional(),
};
const toldQuotes = { quotes: z.array(quote).optional() };
/** What a check step of a method sends to the host. */
export const checkStep = z.strictObject({
	criteria: z.array(key).min(1),
	subjects: z.array(subjectId).optional(),
	excluded: z.array(z.strictObject({ ...pair, because: text })),
	combine: z.enum(["WEAKEST", "LAST_STEP"]).optional(),
	by: z.union([
		z.strictObject({
			by: z.literal("MODEL"),
			role: id,
			instructions: text.optional(),
			tools: z.literal(false).optional(),
			secondLook: z.literal(true).optional(),
		}),
		z.strictObject({
			by: z.enum(["RULE", "TOOL"]),
			name: id.optional(),
			version: id.optional(),
			told: z.array(
				z.union([
					z.strictObject({ ...said, ...toldQuotes, answer: optionKey }),
					z.strictObject({
						...said,
						...toldQuotes,
						value: z.number(),
						total: z.number().positive().optional(),
					}),
					z.strictObject({ ...said, ...toldQuotes, inconclusive: z.literal(true) }),
				]),
			),
		}),
	]),
});
/** What a method concludes by itself. */
export const conclusion = z
	.strictObject({
		kind: findingKind,
		statement: checkText(255),
		explanation: text.optional(),
		basis: z.array(key).min(1).max(8).optional(),
		learning: z.array(key).max(8).optional(),
		severity: checkSeverity.optional(),
		about: subjectId.optional(),
		quotes: z.array(quote).optional(),
		searched: z.array(id).optional(),
		known: id.optional(),
		resolved: z.literal(true).optional(),
	})
	.refine((one) => (one.kind === "NEGATIVE") === (one.severity !== undefined))
	.refine((one) => one.resolved === undefined || one.known !== undefined)
	.refine(
		(one) => one.explanation !== undefined || one.basis !== undefined || one.resolved === true,
	);
/** The answers of the host to a method. */
export const answered = z.array(
	z.strictObject({
		criterion: key,
		subject: subjectId,
		requirement: text.optional(),
		status: z.enum(["ANSWERED", "NOT_APPLICABLE", "INCONCLUSIVE", "NOT_CHECKED"]),
		answer: optionKey.optional(),
		value: z.number().optional(),
		total: z.number().optional(),
	}),
);
export const cause = z.strictObject({
	source: id,
	id,
	at: z.iso.datetime(),
	root: id.optional(),
});
export const question = z.strictObject({ words: text, sources: z.array(ref) });
const base = z.strictObject({
	run: id,
	review: id,
	version,
	dependencies: z.array(version).max(32),
	roles: ref,
	pin,
	cause,
	question: question.optional(),
	targets: z
		.tuple([target], target)
		.refine((xs) => xs.length <= 512 && new Set(xs.map((x) => x.id)).size === xs.length),
});
/** A run of a Workflow version with criteria. It answers them about every subject on the item. */
export const criteriaStart = base
	.omit({ targets: true })
	.extend({ mode: z.literal("official"), questions });
export type CriteriaStart = z.infer<typeof criteriaStart>;
export const reviewStart = z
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
	);
export type ReviewStart = z.infer<typeof reviewStart>;
export const start = z.union([reviewStart, criteriaStart]) satisfies z.ZodType<
	Runtime["start"]["request"]
>;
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
const cursor = id.optional();

export const query = z
	.fromJSONSchema({
		anyOf: readNames.map((op) => {
			const schema = z
				.looseObject({
					properties: z.record(z.string(), z.looseObject({})),
					required: z.array(z.string()),
				})
				.parse(readSchemas[op]);
			return {
				...schema,
				properties: { op: { const: op, type: "string" }, ...schema.properties },
				required: ["op", ...schema.required],
			};
		}),
	})
	.pipe(z.custom<Query>());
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
const validFacts = compile(partFacts);
const fact = <K extends keyof PartFacts>(wanted: K) =>
	z.custom<NonNullable<PartFacts[K]>>((raw) => validFacts.check({ [wanted]: raw })).optional();
const page = span.extend({
	id,
	path: z.string().max(4096),
	text: z.string(),
	plain: z.string(),
	receipt: id,
	partType: z.string().min(1).max(64),
	partKey: z.string().min(1).max(1024),
	version: z.string().min(1).max(1024),
	fields: fact("fields"),
	writer: fact("writer"),
	parent: fact("parent"),
	about: fact("about"),
	aboutNow: fact("aboutNow"),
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

export function readResult<K extends ReadName>(op: K) {
	const validator = compile(readResults[op]);
	return z.custom<ReadResult<K>>((value) => validator.check(value));
}
export function pinnedRead<K extends ReadName>(op: K) {
	return read
		.safeExtend({ result: readResult(op) })
		.refine((value) => value.receipt.query.op === op && validResult(value));
}
function validResult({ receipt: record, result, pages }: Read & { result: ReadResult<ReadName> }) {
	const q = record.query;
	if (result.state !== "opened" && pages.length > 0) {
		return false;
	}
	if (result.state === "gap") {
		return record.status !== "complete";
	}
	if (record.status === "complete" && (result.gap !== undefined || result.cursor !== undefined)) {
		return false;
	}
	if (result.state === "opened") {
		return (
			q.op === "open" &&
			result.item === q.item &&
			result.partType === q.partType &&
			result.partKey === q.partKey &&
			result.field === q.field &&
			(q.version === undefined || result.version === q.version)
		);
	}
	if (result.state === "events") {
		// It always has a gap, so a complete receipt is refused above.
		return q.op === "history" && result.item === q.item && record.matches === result.events.length;
	}
	return (
		record.status !== "complete" ||
		(result.completeAt !== undefined &&
			result.completeAt !== "" &&
			record.matches === result.items.length)
	);
}

export const subjects = z.array(
	z.strictObject({
		id: subjectId,
		partType: subjectType.optional(),
		partKey: partKey.optional(),
		version: id,
		writer: fact("writer"),
		pages: z.array(page),
	}),
);
const fields = { statement, quotes: z.tuple([quote], quote) };
export const observed = z.object({ ...fields, kind: z.literal("observed") });
const missing = z.object({
	...fields,
	kind: z.literal("missing"),
	expected: detail,
	scope,
	search: complete,
});
const claim = z.union([observed, missing]);
const evidence = z.tuple([claim], claim);
const severity = {
	statement: summary,
	severity: problemSeverity,
	why: statement.optional(),
	nextStep: statement.optional(),
	known: id.optional(),
	key: id.optional(),
};
const finding = z.union([
	observed.extend(severity),
	missing.extend({ ...severity, quotes: z.array(quote) }),
]);
export const answer = z.discriminatedUnion("kind", [
	z.object({ kind: z.literal("unchecked"), reason }),
	z.object({ kind: z.literal("partial"), missing: z.tuple([omission], omission) }),
	z.object({ kind: z.literal("checked"), reason: detail, evidence }),
	z.object({
		kind: z.literal("check"),
		judgment: z.discriminatedUnion("outcome", [
			z.object({ outcome: z.literal("MET"), summary, evidence, example: quote.optional() }),
			z.object({
				outcome: z.literal("NOT_MET"),
				summary,
				findings: z.tuple([finding], finding),
			}),
			z.object({ outcome: z.literal("DOES_NOT_APPLY"), summary, evidence }),
			z.object({
				outcome: z.literal("COULD_NOT_DETERMINE"),
				summary,
				evidence,
				question: detail,
				settledBy: detail,
			}),
		]),
	}),
]);
const incomplete = z.literal("INCOMPLETE");
/** What a model can answer. The other reasons state what the platform did, so only the platform gives them. */
export const modelAnswer = z.discriminatedUnion("kind", [
	z.object({ kind: z.literal("unchecked"), reason: incomplete }),
	z.object({
		kind: z.literal("partial"),
		missing: z.array(omission.extend({ reason: incomplete })).min(1),
	}),
	answer.options[2],
	answer.options[3],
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
	const claims = "findings" in j ? j.findings : j.evidence;
	return claims.every((c) => c.kind === "observed" || c.scope === c.search.scope);
}
export function parseAnswer(value: unknown) {
	const stripped: unknown = answer.parse(value);
	if (!correlated(stripped)) {
		throw new Error("UNPROVEN_ABSENCE");
	}
	return stripped;
}
export interface Fault {
	field: string;
	reason:
		| "BAD_QUOTE"
		| "UNPROVEN_ABSENCE"
		| "INVALID_ANSWER"
		| "INVALID_JSON"
		| "INVALID_READ"
		| "TOO_LONG"
		| "NOT_ANSWERED"
		| "ANSWERED_TWICE";
	maximum?: number;
	length?: number;
}
// A refused quote or absence names itself. Every other fault is an invalid answer.
export function failureOf(faults: readonly Fault[]) {
	for (const { reason: why } of faults) {
		if (why === "BAD_QUOTE" || why === "UNPROVEN_ABSENCE") {
			return why;
		}
	}
	return "INVALID_ANSWER";
}
export function faultsOf(issue: z.core.$ZodIssue, prefix?: string): Fault[] {
	const field = [prefix, ...issue.path].filter((part) => part !== undefined).join(".");
	if (issue.code === "invalid_union") {
		// No option matches. The one with the fewest issues is the one that was meant, and it names the fields.
		const [closest] = issue.errors.toSorted((a, b) => a.length - b.length);
		if (closest !== undefined && closest.length > 0) {
			return closest.flatMap((inner) => faultsOf(inner, field === "" ? undefined : field));
		}
	}
	return [
		issue.code === "too_big" && issue.origin === "string"
			? { field: field || "root", reason: "TOO_LONG", maximum: Number(issue.maximum) }
			: { field: field || "root", reason: "INVALID_ANSWER" },
	];
}
const loose = z.looseObject({});
function claimsOf(value: unknown) {
	const top = loose.safeParse(value);
	if (!top.success) {
		return;
	}
	if (top.data.kind === "checked") {
		return { top: top.data, holder: top.data, key: "evidence", path: "" } as const;
	}
	const judgment = loose.safeParse(top.data.judgment);
	if (top.data.kind === "check" && judgment.success) {
		const claims = judgment.data.outcome === "NOT_MET" ? "findings" : "evidence";
		return { top: top.data, holder: judgment.data, key: claims, path: "judgment." } as const;
	}
}
// One wrong claim does not make the other claims wrong. `kept` is the answer without the
// wrong claims. It is absent if the rest cannot stand alone.
export function assess(
	value: unknown,
	reads: readonly Read[],
	shape: typeof answer | typeof modelAnswer = answer,
): { faults: Fault[]; kept?: Answer } {
	const faults: Fault[] = [];
	const at = claimsOf(value);
	const list = at?.holder[at.key];
	let candidate = value;
	if (at && Array.isArray(list)) {
		const items: unknown[] = list;
		const kept: unknown[] = [];
		for (const [i, item] of items.entries()) {
			const field = `${at.path}${at.key}.${i}`;
			const parsed = (at.key === "findings" ? finding : claim).safeParse(item);
			if (!parsed.success) {
				faults.push(...parsed.error.issues.flatMap((issue) => faultsOf(issue, field)));
			} else if (parsed.data.kind === "missing" && !proven(parsed.data, reads)) {
				faults.push({ field, reason: "UNPROVEN_ABSENCE" });
			} else if (verifyQuotes(parsed.data.quotes, reads)) {
				kept.push(item);
			} else {
				faults.push({ field: `${field}.quotes`, reason: "BAD_QUOTE" });
			}
		}
		const holder = { ...at.holder, [at.key]: kept };
		const example = quote.safeParse(holder.example);
		if (holder.example !== undefined && !(example.success && verifyQuotes([example.data], reads))) {
			faults.push({ field: "judgment.example", reason: "BAD_QUOTE" });
			delete holder.example;
		}
		candidate = at.path === "" ? holder : { ...at.top, judgment: holder };
		if (kept.length === 0) {
			return { faults: faults.length > 0 ? faults : [{ field: at.key, reason: "INVALID_ANSWER" }] };
		}
	}
	const parsed = shape.safeParse(candidate);
	if (!parsed.success) {
		return { faults: [...faults, ...parsed.error.issues.flatMap((issue) => faultsOf(issue))] };
	}
	// Each kept absence passed `proven`, which compares its scope with the search.
	const kept: unknown = parsed.data;
	return correlated(kept)
		? { faults, kept }
		: { faults: [...faults, { field: "root", reason: "UNPROVEN_ABSENCE" }] };
}
export function checked(value: unknown, reads: readonly Read[]): Answer {
	const { faults, kept } = assess(value, reads);
	if (kept) {
		return kept;
	}
	return { kind: "unchecked", reason: failureOf(faults) };
}

const branch = z.union([
	z.strictObject({ id, ok: z.literal(true), value: z.unknown() }),
	z.strictObject({ id, ok: z.literal(false), reason }),
]);
export function answers(ids: string[], output: unknown, reads: readonly Read[] = []): Answer[] {
	const rows = new Map<string, unknown[]>();
	if (Array.isArray(output)) {
		for (const item of output) {
			const row = z.object({ id }).safeParse(item);
			if (row.success) {
				rows.set(row.data.id, [...(rows.get(row.data.id) ?? []), item]);
			}
		}
	}
	return ids.map((wanted): Answer => {
		const found = rows.get(wanted);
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
			kind: z.enum(["checked", "partial", "check", "unchecked"]),
			id: id.optional(),
			readers: z.never().optional(),
		})
		.refine((value) => (value.kind === "check") === (value.id !== undefined));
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
		(q.op === "search" || q.op === "follow") &&
		q.item === c.search.pin.work &&
		q.partKey === undefined &&
		q.cursor === undefined &&
		// A follow proves an absence only when it starts at the item.
		(q.op === "search"
			? q.partType === c.scope && q.text === c.expected
			: q.partType === undefined &&
				q.incoming !== true &&
				q.relation === c.scope &&
				q.relation === c.expected) &&
		reads.some((r) => r.receipt.status === "complete" && equal(c.search, complete.parse(r.receipt)))
	);
}
