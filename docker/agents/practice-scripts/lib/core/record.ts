import { z } from "zod";

export const decimalIdSchema = z.string().regex(/^[1-9][0-9]*$/u);
export const commitIdSchema = z.string().regex(/^(?:[0-9a-f]{40}|[0-9a-f]{64})$/u);

export interface RecordReader {
	record: (name: string) => Promise<{ status: "ABSENT" } | { status: "FOUND"; text: string }>;
}

/** A missing or unreadable capture has no value that the workflow can judge. */
export const captureFailure = (message: string) =>
	new Error(message, {
		cause: { reason: "NOT_CAPTURED", message },
	});

export async function readRecordJson(reader: RecordReader, name: string): Promise<unknown> {
	const record = await reader.record(name);
	if (record.status === "ABSENT") {
		return null;
	}
	try {
		return JSON.parse(record.text);
	} catch {
		throw captureFailure(`${name} is not valid JSON.`);
	}
}
