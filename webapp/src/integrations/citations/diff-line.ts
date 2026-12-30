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
