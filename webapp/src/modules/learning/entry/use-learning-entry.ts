import { useQuery } from "@tanstack/react-query";

import { getLearningEntryOptions } from "@/api/@tanstack/react-query.gen";
import type { LearningKind } from "@/api/types.gen";
import { lastReadState } from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import type { EntryPageProps } from "./EntryPage";

/** One entry for its page. A key that names no entry of this kind answers no entry. */
export function useLearningEntry(
	workspaceSlug: string,
	key: string,
	kind: LearningKind,
): EntryPageProps["state"] {
	const options = getLearningEntryOptions({ path: { workspaceSlug, key } });
	const read = useQuery(options);
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	if (read.isError && problemStatusOf(read.error) === 404) {
		return { status: "ready" };
	}
	return lastReadState(read, (entry) => ({
		status: "ready" as const,
		...(entry.kind === kind && { entry }),
	}));
}
