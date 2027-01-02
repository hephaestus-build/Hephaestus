import { skipToken, useQuery } from "@tanstack/react-query";

import { getLearningEntryOptions } from "@/api/@tanstack/react-query.gen";
import type { LearningKind } from "@/api/types.gen";
import { lastReadState } from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import type { EntryPageProps } from "./EntryPage";

/** One entry. A key that names no entry, or one of another kind than asked for, answers no entry. */
export function useLearningEntry(
	workspaceSlug: string,
	key: string,
	kind?: LearningKind,
): EntryPageProps["state"] {
	const options = getLearningEntryOptions({ path: { workspaceSlug, key } });
	const read = useQuery(options);
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	if (read.isError && problemStatusOf(read.error) === 404) {
		return { status: "ready" };
	}
	return lastReadState(read, (entry) => ({
		status: "ready" as const,
		...((kind === undefined || entry.kind === kind) && { entry }),
	}));
}

export function usePracticeEntryName(workspaceSlug: string, key: string | undefined) {
	const options = getLearningEntryOptions({ path: { workspaceSlug, key: key ?? "" } });
	const entry = useQuery({
		...options,
		queryFn: key === undefined ? skipToken : options.queryFn,
	}).data;
	return entry?.type === "PRACTICE" ? entry.name : undefined;
}
