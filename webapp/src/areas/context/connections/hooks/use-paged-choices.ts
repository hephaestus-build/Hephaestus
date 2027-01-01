import { type UseMutationOptions, useMutation } from "@tanstack/react-query";
import { useState } from "react";

import type { GitLabTokenValidationRequest } from "@/api/types.gen";
import type { PagedChoices } from "@/areas/context/connections/admin/integrations/gitlab-setup/PagedChoiceList";
import { hasText } from "@/lib/text";

interface PageRequest {
	body: GitLabTokenValidationRequest;
	query?: { cursor?: string; search?: string };
}

/**
 * A GitLab list for the setup, one page at a time. The read is a POST, so the token travels in the
 * body and never in a URL or a cache key, and the newest read decides what the list shows.
 *
 * @param isCurrent whether a read stands for the token and the choice on the page; an answer to an
 *   earlier one lends the list no items
 */
export function usePagedChoices<Item, ReadError>(
	mutation: UseMutationOptions<{ content: Item[]; nextCursor?: string }, ReadError, PageRequest>,
	isCurrent: (body: GitLabTokenValidationRequest) => boolean,
) {
	const list = useMutation({ ...mutation, gcTime: 0 });
	// The cursors of the pages from the second to the one shown. GitLab gives no total, so the list
	// remembers the way back.
	const [trail, setTrail] = useState<readonly string[]>([]);
	const [retryError, setRetryError] = useState<ReadError | null>(null);

	const shown =
		list.variables !== undefined && isCurrent(list.variables.body) ? list.variables : undefined;
	const search = shown?.query?.search ?? "";
	const error = list.error ?? (list.isPending ? retryError : null);

	const readPage = (
		body: GitLabTokenValidationRequest,
		nextTrail: readonly string[],
		nextSearch: string,
		onSuccess?: () => void,
	) => {
		setTrail(nextTrail);
		// This read replaces a retry that still runs, and TanStack drops the callbacks of a replaced read.
		setRetryError(null);
		const cursor = nextTrail.at(-1);
		list.mutate(
			{
				body,
				query: {
					...(cursor === undefined ? {} : { cursor }),
					...(hasText(nextSearch) ? { search: nextSearch } : {}),
				},
			},
			{ onSuccess },
		);
	};

	let choices: PagedChoices<Item> = { status: "loading" };
	if (shown !== undefined && error !== null) {
		choices = {
			status: "error",
			error,
			pending: list.isPending,
			onRetry: () => {
				if (!list.isPending) {
					setRetryError(error);
					list.mutate(shown, { onSettled: () => setRetryError(null) });
				}
			},
		};
	} else if (shown !== undefined && list.isSuccess) {
		choices = {
			status: "ready",
			items: list.data.content,
			page: trail.length + 1,
			hasNextPage: list.data.nextCursor !== undefined,
			search,
		};
	}

	return {
		choices,
		isPending: list.isPending,
		/** Whether a read for the token and the choice on the page was sent. */
		wasRead: shown !== undefined,
		/** Reads the first page of the whole list. */
		readFirstPage: (body: GitLabTokenValidationRequest, onSuccess?: () => void) =>
			readPage(body, [], "", onSuccess),
		reset: () => {
			setRetryError(null);
			list.reset();
		},
		onSearch: (nextSearch: string) => {
			if (shown !== undefined) {
				readPage(shown.body, [], nextSearch);
			}
		},
		onPreviousPage: () => {
			if (shown !== undefined) {
				readPage(shown.body, trail.slice(0, -1), search);
			}
		},
		onNextPage: () => {
			if (shown !== undefined && list.data?.nextCursor !== undefined) {
				readPage(shown.body, [...trail, list.data.nextCursor], search);
			}
		},
	};
}
