import { hashKey, useQuery } from "@tanstack/react-query";
import { subDays } from "date-fns";
import { useState } from "react";

import { listWorkItemsOptions } from "@/api/@tanstack/react-query.gen";
import { listWorkItems } from "@/api/sdk.gen";
import type { CursorPageDtoWorkItemRow, WorkItemRow } from "@/api/types.gen";
import type { CopyWorkActionProps } from "@/areas/work/CopyWorkAction";
import { copyCount, WORK_COPY_LIMIT, workCopy } from "@/areas/work/work-copy";
import type { WorkQuestion } from "@/areas/work/work-question";
import { copyRichText } from "@/lib/clipboard";
import { fromDayParam } from "@/lib/date-range-search";
import { formatDayRange } from "@/lib/dates";
import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** The largest page that the server gives. */
const PAGE_SIZE = 50;

export interface WorkCopyRequest {
	workspaceSlug: string;
	/** `undefined` reads nothing. */
	question: WorkQuestion | undefined;
	/** Whose work it is, as the heading of the text names it. */
	title: string;
	/** The work of several people: each line names its author. */
	people: boolean;
}

/** Reads the list page by page up to the limit of a copy. One page that fails fails the whole read. */
async function readWork(
	workspaceSlug: string,
	question: WorkQuestion | undefined,
	signal: AbortSignal,
): Promise<CursorPageDtoWorkItemRow> {
	const content: WorkItemRow[] = [];
	let nextCursor: string | undefined;
	do {
		const { data } = await listWorkItems({
			path: { workspaceSlug },
			query: { ...question?.filters, size: PAGE_SIZE, cursor: nextCursor },
			signal,
			throwOnError: true,
		});
		content.push(...data.content);
		nextCursor = data.nextCursor;
	} while (nextCursor !== undefined && content.length < WORK_COPY_LIMIT);
	return { content, nextCursor };
}

/**
 * The work of a period as text, or `undefined` for a question without a period of activity. It
 * reads the list again each time the preview opens. The preview and the clipboard hold the same
 * text.
 */
export function useWorkCopy({
	workspaceSlug,
	question,
	title,
	people,
}: WorkCopyRequest): CopyWorkActionProps | undefined {
	const [openFor, setOpenFor] = useState<string>();
	const { of, from, to } = question?.filters ?? {};
	const first = fromDayParam(from);
	const after = fromDayParam(to);
	const days =
		of === "activity" && first && after ? formatDayRange(first, subDays(after, 1)) : undefined;
	const options = listWorkItemsOptions({
		path: { workspaceSlug },
		query: { ...question?.filters, size: WORK_COPY_LIMIT },
	});
	const subject = hashKey(options.queryKey);
	// Another question closes the preview, so it is not open again when the reader comes back.
	if (openFor !== undefined && openFor !== subject) {
		setOpenFor(undefined);
	}
	const open = openFor === subject && days !== undefined;
	const list = useQuery({
		queryKey: options.queryKey,
		queryFn: async ({ signal }) => readWork(workspaceSlug, question, signal),
		enabled: open,
		gcTime: 0,
		staleTime: 0,
		refetchOnWindowFocus: false,
	});
	useQueryReadRefusal(options.queryKey, list.isError, list.error);
	return days === undefined
		? undefined
		: {
				open,
				onOpenChange: (next) => setOpenFor(next ? subject : undefined),
				state: panelState(list, (page) =>
					// A text that a new read is about to replace is never offered.
					list.fetchStatus === "idle"
						? {
								status: "ready" as const,
								copy: workCopy(page, {
									title: `${title}, ${days}`,
									people,
								}),
							}
						: { status: "loading" as const },
				),
				onCopy: (content) => {
					void copyRichText(content, `Copied ${copyCount(content)}`).then((copied) => {
						if (copied) {
							setOpenFor(undefined);
						}
					});
				},
			};
}
