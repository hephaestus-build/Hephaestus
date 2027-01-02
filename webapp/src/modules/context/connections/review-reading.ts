import {
	retainedReadFailure,
	type RetainedReadState,
} from "@/runtime/tanstack-query/retained-read";

/** Only the acting connection can review a shared repository. A failed refresh cannot confirm readiness. */
export function reviewReading(
	selection: { state: RetainedReadState } & (
		| { entries: readonly { state?: string; acting?: boolean }[] }
		| { collections: readonly { state: string }[] }
	),
) {
	const { state } = selection;
	if (state.status === "loading") {
		return "loading";
	}
	if (retainedReadFailure(state)) {
		return "unavailable";
	}
	if (("collections" in selection ? selection.collections : selection.entries).length === 0) {
		return "empty";
	}
	const selected =
		"collections" in selection
			? selection.collections
			: selection.entries.filter((entry) => entry.acting === true);
	if (selected.some((entry) => entry.state === "reading")) {
		return "ready";
	}
	if (selected.some((entry) => entry.state === "importing")) {
		return "waiting";
	}
	return "unavailable";
}
