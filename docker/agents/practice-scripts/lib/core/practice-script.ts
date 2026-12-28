/** The neutral author API. A domain kit validates item and supplies domain reads. */
import {
	REASONS,
	type Citation,
	type Reason,
	type PracticeInputs,
	type ItemRef,
} from "./contract.ts";

export type {
	Candidate,
	Citation,
	ClaimBasis,
	Coverage,
	EvidenceLocation,
	Example,
	Facts,
	InapplicabilityWarrant,
	NonEmpty,
	Omission,
	OpenQuestion,
	Outcome,
	PreparedContext,
	Problem,
	Reason,
	ReviewLead,
	ReviewOptions,
	SearchWarrant,
	SessionCandidate,
	Severity,
	AboutRole,
	Origin,
	ItemRef,
	ReviewScope,
	PracticeInputs,
	ReadReceipt,
} from "./contract.ts";

export type UnratedReason = Reason | "cancelled";
export interface Evidence {
	record: (name: string) => Promise<{ status: "FOUND"; text: string } | { status: "ABSENT" }>;
	citeRecord: (name: string, startLine: number, endLine?: number) => Promise<Citation>;
}
/** What a kit reads of a review's scope: a scan reads its one file, any other review the change. */
export type ReadingScope = { kind: "ITEM" } | { kind: "SCAN"; item: Pick<ItemRef, "path"> };
/** What a kit needs to read the work, as a read step of a workflow gives it. */
export type ReadingContext = Pick<PracticeInputs, "kind" | "item"> & {
	evidence: Evidence;
	scope: ReadingScope;
};
export class UnratedError extends Error {
	readonly reason: UnratedReason;

	constructor(reason: UnratedReason, message?: string) {
		super(message ?? `not rated: ${reason}`);
		this.name = "UnratedError";
		this.reason = reason;
	}
}

interface CaptureFailure {
	readonly reason: UnratedReason;
	readonly message: string;
}
const failedCaptures: CaptureFailure[] = [];

/**
 * A failure of a kit to trust what the capture holds. The host counts it as a failed read of this
 * program, so that code which catches it decides nothing from it.
 */
export function captureFailure(reason: UnratedReason, message: string): UnratedError {
	failedCaptures.push({ reason, message });
	return new UnratedError(reason, message);
}

export const captureFailureDetails = (): readonly CaptureFailure[] => failedCaptures;

/**
 * The text of a captured record parsed as JSON, or null when the record was not captured.
 * Malformed JSON and failed reads throw `UnratedError("unavailable")`.
 */
export async function readRecordJson(
	evidence: Pick<Evidence, "record">,
	name: string,
): Promise<unknown> {
	const record = await evidence.record(name);
	if (record.status === "ABSENT") {
		return null;
	}
	try {
		return JSON.parse(record.text);
	} catch {
		throw captureFailure("unavailable", `${name} is not valid JSON`);
	}
}

/** A program is not type-checked when it runs, so its error can hold a reason that does not exist. */
export function reasonOf(error: unknown): UnratedReason {
	if (error instanceof UnratedError) {
		const { reason } = error;
		return reason === "cancelled" || REASONS.includes(reason) ? reason : "error";
	}
	if (error instanceof Error && (error.name === "AbortError" || error.name === "TimeoutError")) {
		return "deadline";
	}
	return "error";
}

export { z } from "zod";
