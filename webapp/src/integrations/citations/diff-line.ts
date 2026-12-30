import type { EvidenceLine } from "@/api/types.gen";

// The server supplies the line text without a diff marker.
export function diffLine({ oldLine: old, newLine: next, text }: EvidenceLine) {
	if (old === undefined && next !== undefined) {
		return { old, next, kind: "add", line: `+${text}` };
	}
	if (next === undefined && old !== undefined) {
		return { old, next, kind: "del", line: `-${text}` };
	}
	return { old, next, kind: "context", line: ` ${text}` };
}

// Reserve room for the outbound mark and the touch target in both number columns.
export function linkedGutter(lines?: readonly EvidenceLine[]) {
	let digits = 0;
	for (const line of lines ?? []) {
		if (line.url !== undefined) {
			digits = Math.max(
				digits,
				String(line.oldLine ?? "").length,
				String(line.newLine ?? "").length,
			);
		}
	}
	return digits === 0 ? undefined : `max(3.25rem, calc(${digits}ch + 1.5rem))`;
}
