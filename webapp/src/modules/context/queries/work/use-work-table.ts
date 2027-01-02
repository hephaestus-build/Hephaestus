import { useQuery } from "@tanstack/react-query";

import { getWorkCountsOptions } from "@/api/@tanstack/react-query.gen";
import type { ProviderOrigin } from "@/api/types.gen";
import { keepsLastRead, lastReadState, readRetry } from "@/lib/panel-state";
import type { WorkQuestion } from "@/modules/context/queries/work/work-question";
import {
	type CountedBy,
	groupsOfCounts,
	type WorkTableState,
} from "@/modules/context/queries/work/work-table";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { readPerConnection } from "./read-per-connection";

export interface WorkTableRequest extends CountedBy {
	workspaceSlug: string;
	/** `undefined` reads nothing. */
	question: WorkQuestion | undefined;
	/** The connections that the reader sees, in one order. */
	connections: readonly ProviderOrigin[];
}

/** The groups of the work of a question, each with its number and its latest items. */
export function useWorkTable({
	workspaceSlug,
	question,
	connections,
	by,
	listLink,
	personLink,
	statusName,
}: WorkTableRequest): WorkTableState | undefined {
	const options = getWorkCountsOptions({
		path: { workspaceSlug },
		query: { ...question?.filters, by: [by] },
	});
	const read = useQuery({
		...options,
		queryKeyHashFn: readPerConnection(connections.map(({ sourceKey }) => sourceKey)),
		enabled: question !== undefined,
	});
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	if (question === undefined) {
		return undefined;
	}
	return lastReadState(read, (counts) => ({
		status: "ready" as const,
		groups: groupsOfCounts(counts, { by, listLink, personLink, statusName }),
		current: question.period === undefined,
		cut: counts.moreGroups,
		incomplete: counts.incomplete,
		refreshFailure: keepsLastRead(read) ? { error: read.error, ...readRetry(read) } : undefined,
	}));
}
