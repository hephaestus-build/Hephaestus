import { z } from "zod";

import type { EvidencePlace, ResultList, ReviewPractice, ReviewTraceResult } from "@/api/types.gen";
import type { Call } from "@/areas/reviews/admin/practice-reviews/review-call-types";
import { evidenceSourceDef } from "@/components/practice-vocabulary/evidence-source-defs";

const placeSchema = z.object({
	id: z.string().min(1).optional(),
	path: z.string(),
	line: z.number().int(),
	endLine: z.number().int(),
	quote: z.string(),
	source: z.string(),
	label: z.string().optional(),
	change: z.enum(["added", "removed", "unchanged"]).optional(),
	by: z.string().optional(),
	call: z.string().optional(),
	context: z
		.object({ startLine: z.number().int().positive(), lines: z.array(z.string()).max(80) })
		.optional(),
});

const resultContext = z.object({
	person: z.string().nullable(),
	reason: z.string().optional(),
	evidence: z.array(placeSchema).optional(),
});

const facts = z.object({
	read: z.array(
		z.object({
			source: z.string(),
			read: z.number().int().nonnegative(),
			of: z.number().int().nonnegative(),
			missed: z.array(z.string()).optional(),
		}),
	),
	agents: z.object({
		asked: z.number().int().nonnegative(),
		failed: z.number().int().nonnegative(),
	}),
	notCaptured: z.array(z.string()),
});

const recordedContext = z.object({
	results: z.record(z.guid(), resultContext).optional(),
	people: z.record(z.string(), z.string()).optional(),
	practiceFacts: z.record(z.string(), facts).optional(),
});

const recordedCalls = z.array(
	z.object({
		id: z.string().min(1).max(128),
		parent: z.string().optional(),
		kind: z.enum(["AGENT", "WORKFLOW"]),
		phase: z.string().optional(),
		label: z.string().optional(),
		model: z.enum(["quick", "strong"]).optional(),
		effort: z.string().optional(),
		status: z.enum(["RUNNING", "SUCCEEDED", "FAILED", "STOPPED"]),
		askedAt: z.iso.datetime(),
		startedAt: z.iso.datetime().optional(),
		endedAt: z.iso.datetime().optional(),
		asked: z.union([
			z.object({
				prompt: z.string(),
				data: z.unknown().optional(),
				parts: z.array(z.object({ title: z.string(), paths: z.array(z.string()) })),
			}),
			z.object({
				workflow: z.string(),
				practices: z.array(z.string()),
				people: z.array(z.string()),
				args: z.unknown().optional(),
			}),
		]),
		answer: z.unknown().optional(),
		failure: z
			.object({ reason: z.string(), message: z.string(), at: z.string().optional() })
			.optional(),
		did: z
			.array(
				z.object({
					at: z.number(),
					tool: z.string(),
					on: z.string(),
					failed: z.literal(true).optional(),
				}),
			)
			.optional(),
		refused: z
			.array(z.object({ at: z.number(), answer: z.unknown(), reason: z.string() }))
			.optional(),
		facts: facts.optional(),
		log: z.array(z.object({ at: z.number(), text: z.string() })).optional(),
		tokens: z.number().int().nonnegative().optional(),
		practiceSlugs: z.array(z.string()).optional(),
		attempt: z.number().int().nonnegative().optional(),
		inputTokens: z.number().int().nonnegative().optional(),
		outputTokens: z.number().int().nonnegative().optional(),
		cachedTokens: z.number().int().nonnegative().optional(),
		cost: z
			.object({
				priced: z.boolean(),
				includesUpperBound: z.boolean(),
				costUsd: z
					.string()
					.regex(/^\d+(?:\.\d+)?$/u)
					.nullable(),
			})
			.optional(),
	}),
);

export function caseCalls(trace: object | null | undefined): Call[] | undefined {
	if (trace == null) {
		return;
	}
	return recordedCalls.safeParse(Reflect.get(trace, "calls")).data;
}

export type ReviewCaseContext = z.infer<typeof recordedContext>;
export type ReviewCasePlace = z.infer<typeof placeSchema>;
export interface ReviewCaseSubject {
	kind: "person" | "work";
	id: string;
	name: string;
}

interface ResultContext {
	subject?: ReviewCaseSubject;
	places?: ReviewCasePlace[];
	reason?: string;
}

export type CaseResult = ReviewTraceResult & { practiceName: string; context?: ResultContext };
export type CaseResultSummary = Pick<
	CaseResult,
	"id" | "practiceSlug" | "practiceName" | "outcome" | "context"
>;

export function caseContext(read: object | null | undefined): ReviewCaseContext | undefined {
	if (read == null) {
		return;
	}
	return recordedContext.safeParse(Reflect.get(read, "caseContext")).data;
}

export function evidencePlaceKey({ sourceKind, path, startLine, endLine, side }: EvidencePlace) {
	return JSON.stringify([sourceKind, path, startLine, endLine, side]);
}

/** Fit today's authorized results to the same evidence and subject model as a recorded case. */
export function caseResults(
	practices: ReviewPractice[],
	results: ReviewTraceResult[],
	context: ReviewCaseContext | undefined,
): CaseResult[] {
	const names = new Map(
		practices.map(({ practiceSlug, practiceName }) => [practiceSlug, practiceName]),
	);
	return results.map((result) => ({
		...result,
		practiceName: names.get(result.practiceSlug) ?? result.practiceSlug,
		context: result.evidenceHidden ? undefined : resultContextFor(result.id, context),
	}));
}

export function ownCaseResults(
	results: ResultList[],
	context: ReviewCaseContext | undefined,
): CaseResultSummary[] {
	return results.map((result) => ({ ...result, context: resultContextFor(result.id, context) }));
}

function resultContextFor(
	id: string,
	context: ReviewCaseContext | undefined,
): ResultContext | undefined {
	const recorded = context?.results?.[id];
	if (recorded === undefined) {
		return;
	}
	return {
		subject: caseSubject(recorded.person, context?.people),
		places: recorded.evidence,
		reason: recorded.reason,
	};
}

function caseSubject(
	person: string | null,
	people: Record<string, string> | undefined,
): ReviewCaseSubject | undefined {
	if (person === null) {
		return { kind: "work", id: "work", name: "Work as a whole" };
	}
	const name = people?.[person];
	if (name === undefined) {
		return;
	}
	return { kind: "person", id: person, name };
}

export function caseSubjectKey(subject: ReviewCaseSubject | undefined) {
	return subject === undefined ? "" : `${subject.kind}:${subject.id}`;
}

export function groupCaseResults<T extends CaseResultSummary>(
	results: readonly T[],
	by: "practice" | "person",
) {
	const groups = new Map<string, { label: string; results: T[] }>();
	for (const result of results) {
		const subject = result.context?.subject;
		const key = by === "practice" ? result.practiceSlug : caseSubjectKey(subject);
		const label =
			by === "practice" ? result.practiceName : (subject?.name ?? "Subject unavailable");
		const group = groups.get(key) ?? { label, results: [] };
		group.results.push(result);
		groups.set(key, group);
	}
	return [...groups].sort(([, a], [, b]) => (by === "person" ? a.label.localeCompare(b.label) : 0));
}

export function asEvidencePlace(place: ReviewCasePlace): EvidencePlace {
	const code = evidenceSourceDef(place.source).locator === "code";
	const side = place.change === "removed" ? "OLD" : "NEW";
	return {
		sourceKind: place.source,
		path: place.path,
		startLine: code ? place.line : null,
		endLine: code ? place.endLine : null,
		side: code ? side : null,
	};
}

export function quoteFacts(places: ReviewCasePlace[] | undefined, location: EvidencePlace) {
	return places?.find(
		(detail) => evidencePlaceKey(asEvidencePlace(detail)) === evidencePlaceKey(location),
	);
}
