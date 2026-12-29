import type { ResultOutcome } from "@/api/types.gen";

interface Answer {
	outcome: ResultOutcome;
}

export function reviewChange(previous: readonly Answer[], current: readonly Answer[]) {
	if (current.length === 0 && previous.length === 0) {
		return { order: 3, label: "Earlier reviews only" };
	}
	if (current.length === 0) {
		return { order: 1, label: "No result this time" };
	}
	if (previous.length === 0) {
		return { order: 1, label: "No previous result" };
	}
	if (current.length > 1 || previous.length > 1) {
		return { order: 1, label: "Multiple results" };
	}
	if (current[0]?.outcome === previous[0]?.outcome) {
		return { order: 2, label: "Same outcome" };
	}
	return { order: 0, label: current[0]?.outcome === "MET" ? "Now met" : "Outcome changed" };
}
