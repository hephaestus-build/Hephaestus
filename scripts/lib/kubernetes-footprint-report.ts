import { isRecord } from "./json.ts";
import { percentile } from "./statistics.ts";

function nonnegative(value: unknown): value is number {
	return typeof value === "number" && Number.isFinite(value) && value >= 0;
}

/** An attempt's monotonic phase timestamps, in milliseconds from one clock. No message or prompt text. */
export interface QueueObservation {
	id: string;
	kind: "review" | "composition" | "conversation";
	submitted: number;
	eligible: number;
	granted: number;
	firstEvent?: number;
}

function optionalPhase(value: unknown, floor: number): value is number | undefined {
	return value === undefined || (nonnegative(value) && value >= floor);
}

export function parseQueueObservation(value: unknown): QueueObservation {
	if (
		!isRecord(value) ||
		typeof value.id !== "string" ||
		(value.kind !== "review" && value.kind !== "composition" && value.kind !== "conversation") ||
		!nonnegative(value.submitted) ||
		!nonnegative(value.eligible) ||
		!nonnegative(value.granted) ||
		value.submitted > value.eligible ||
		value.eligible > value.granted ||
		!optionalPhase(value.firstEvent, value.granted)
	) {
		throw new Error("Invalid queue observation: require ordered phases");
	}
	return {
		id: value.id,
		kind: value.kind,
		submitted: value.submitted,
		eligible: value.eligible,
		granted: value.granted,
		...(value.firstEvent === undefined ? {} : { firstEvent: value.firstEvent }),
	};
}

/** Missing data stays null. The sample count is part of every percentile claim. */
export function distribution(values: readonly number[]) {
	return {
		count: values.length,
		p50: percentile(values, 0.5),
		p95: percentile(values, 0.95),
		max: values.length > 0 ? Math.max(...values) : null,
	};
}

function milliseconds(values: readonly number[]) {
	const result = distribution(values);
	return { count: result.count, p50Ms: result.p50, p95Ms: result.p95, maxMs: result.max };
}

export function queueReport(observations: readonly QueueObservation[]) {
	const summarize = (kind: QueueObservation["kind"]) => {
		const rows = observations.filter((row) => row.kind === kind);
		return {
			capacity: milliseconds(rows.map((row) => row.granted - row.eligible)),
			intentionalConversationWait: milliseconds(
				(kind === "conversation" ? rows : []).map((row) => row.eligible - row.submitted),
			),
			readinessWait: milliseconds(
				(kind === "conversation" ? [] : rows).map((row) => row.eligible - row.submitted),
			),
			upstreamFirstEvent: milliseconds(
				rows.flatMap((row) => (row.firstEvent === undefined ? [] : [row.firstEvent - row.granted])),
			),
			endToEnd: milliseconds(rows.map((row) => row.granted - row.submitted)),
			sufficientForObjectives: rows.length >= 200,
		};
	};
	return {
		review: summarize("review"),
		composition: summarize("composition"),
		conversation: summarize("conversation"),
	};
}

/** A whole number above zero, or an error that names the option. */
export function positiveInteger(value: string, option: string): number {
	const parsed = Number(value);
	if (!/^\d+$/u.test(value) || !Number.isSafeInteger(parsed) || parsed < 1) {
		throw new Error(`${option} must be a whole number above 0, but is "${value}"`);
	}
	return parsed;
}
