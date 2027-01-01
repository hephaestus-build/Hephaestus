import {
	retainedReadFailure,
	type RetainedReadState,
} from "@/runtime/tanstack-query/retained-read";

/** Only the acting connection can review a shared repository. A failed refresh cannot confirm readiness. */
export function reviewReading({
	state,
	entries,
}: {
	state: RetainedReadState;
	entries: readonly { state?: string; acting?: boolean }[];
}) {
	if (state.status === "loading") {
		return "loading";
	}
	if (retainedReadFailure(state)) {
		return "unavailable";
	}
	if (entries.length === 0) {
		return "empty";
	}
	const selected = entries.filter((entry) => entry.acting === true);
	if (selected.some((entry) => entry.state === "reading")) {
		return "ready";
	}
	if (selected.some((entry) => entry.state === "importing")) {
		return "waiting";
	}
	return "unavailable";
}
