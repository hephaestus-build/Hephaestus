import type { Call, CallEnd } from "./contract.ts";

const RECORD_BYTES = 128 * 1024;
const LOG_BYTES = 64 * 1024;
const CUT = "[The journal cut this text at its size limit.]";

export function bytesOf(value: unknown): number {
	return Buffer.byteLength(JSON.stringify(value));
}

export function askedFor(
	asked: Extract<Call["asked"], { prompt: string }>,
): Extract<Call["asked"], { prompt: string }> {
	if (bytesOf(asked) <= RECORD_BYTES) {
		return asked;
	}
	const data = asked.data === undefined ? undefined : CUT;
	const prefix = { ...asked, data, parts: [] };
	if (bytesOf(prefix) > RECORD_BYTES - 1024) {
		let end = Math.min(asked.prompt.length, Math.floor(RECORD_BYTES / 2));
		while (
			bytesOf({ ...prefix, prompt: `${asked.prompt.slice(0, end)}${CUT}` }) >
			RECORD_BYTES - 1024
		) {
			end = Math.floor(end / 2);
		}
		prefix.prompt = `${asked.prompt.slice(0, end).toWellFormed()}\n${CUT}`;
	}
	return { ...prefix, parts: [cutPart(asked.parts.length)] };
}

function cutPart(count: number) {
	return {
		title: `[${count} parts omitted at the journal size limit.]`,
		paths: [],
		sources: [],
		characters: 0,
	};
}

function bounded<T>(limit: number, cut: () => T) {
	const entries: T[] = [];
	const cutBytes = bytesOf(cut()) + 1;
	let size = 2;
	let ended = false;
	return {
		entries,
		push(value: T) {
			if (ended) {
				return false;
			}
			const bytes = bytesOf(value) + 1;
			if (size + bytes + cutBytes > limit) {
				entries.push(cut());
				ended = true;
			} else {
				entries.push(value);
				size += bytes;
			}
			return true;
		},
	};
}

export const logRecord = () =>
	bounded<{ at: number; text: string }>(LOG_BYTES, () => ({ at: Date.now(), text: CUT }));
export const refusedRecord = () =>
	bounded<NonNullable<CallEnd["refused"]>[number]>(RECORD_BYTES, () => ({
		at: Date.now(),
		answer: null,
		reason: CUT,
	}));
export const toolRecord = () =>
	bounded<NonNullable<CallEnd["did"]>[number]>(RECORD_BYTES, () => ({
		at: Date.now(),
		tool: "journal",
		on: CUT,
	}));
