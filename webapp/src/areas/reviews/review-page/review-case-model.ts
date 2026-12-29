import { z } from "zod";

import type { ResultList, ReviewPractice, ReviewTraceResult } from "@/api/types.gen";
import type { CitationPlace } from "@/areas/reviews/admin/practice-reviews/ResultEvidence";
import { developerLabel } from "@/areas/reviews/admin/practice-reviews/review-format";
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

const recordedContext = z.object({
	results: z.record(z.guid(), resultContext).optional(),
	people: z.record(z.string(), z.string()).optional(),
});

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

export function evidencePlaceKey({ sourceKind, path, startLine, endLine, side }: CitationPlace) {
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
		context: result.evidenceHidden
			? undefined
			: {
					...resultContextFor(result.id, context),
					subject: traceSubject(result.subject),
				},
	}));
}

function traceSubject(subject: ReviewTraceResult["subject"]): ReviewCaseSubject | undefined {
	if (!subject) {
		return;
	}
	const { person } = subject;
	return person === null
		? caseSubject(null, undefined)
		: { kind: "person", id: person.accountId, name: developerLabel(person) };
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

export function asEvidencePlace(place: ReviewCasePlace): CitationPlace {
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

export function quoteFacts(places: ReviewCasePlace[] | undefined, location: CitationPlace) {
	return places?.find(
		(detail) => evidencePlaceKey(asEvidencePlace(detail)) === evidencePlaceKey(location),
	);
}
