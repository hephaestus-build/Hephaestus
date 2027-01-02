import { skipToken, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	getFeedbackCardOptions,
	getOwnPracticePageFeedbackQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { FeedbackCard, GetOwnPracticePageFeedbackResponse } from "@/api/types.gen";
import { panelState } from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import type { CopyOnTheWorkProps } from "@/modules/mentoring/conversations/feedback/CopyOnTheWork";
import { toCopyOnTheWork } from "@/modules/mentoring/conversations/feedback/own-copy-on-the-work";

/**
 * The copy on the work of one piece of the reader's own feedback. The result is `undefined` for the
 * uniform 404, which is every feedback that has no copy for this reader.
 */
export function useOwnCopyOnTheWork(
	workspaceSlug: string,
	feedbackId: string,
): CopyOnTheWorkProps["state"] | undefined {
	const queryClient = useQueryClient();
	const cardOptions = getFeedbackCardOptions({ path: { workspaceSlug, feedbackId } });

	// A closed card says the page read's summary. Read the page again when a card read shows that the
	// copy has moved on, so the two never disagree.
	const pageKey = getOwnPracticePageFeedbackQueryKey({ path: { workspaceSlug } });
	const reconcilePage = (read: FeedbackCard | undefined) => {
		const summary = queryClient
			.getQueryData<GetOwnPracticePageFeedbackResponse>(pageKey)
			?.find((feedback) => feedback.id === feedbackId)?.copy;
		const deadline = read?.copyState === "STAGED" ? read.deadlineAt : undefined;
		if (
			summary !== undefined &&
			(summary?.state !== read?.copyState || summary?.deadline?.getTime() !== deadline?.getTime())
		) {
			void queryClient.invalidateQueries({ queryKey: pageKey, exact: true });
		}
	};
	const readCard = cardOptions.queryFn;

	const card = useQuery({
		...cardOptions,
		queryFn:
			typeof readCard === "function"
				? async (context) => {
						try {
							const read = await readCard(context);
							reconcilePage(read);
							return read;
						} catch (error) {
							if (problemStatusOf(error) === 404) {
								reconcilePage(undefined);
							}
							throw error;
						}
					}
				: skipToken,
		// The copy moves on without this page, so each time the reader opens it, it is read.
		staleTime: 0,
	});

	if (card.isError && problemStatusOf(card.error) === 404) {
		return undefined;
	}
	return panelState(card, (read) => ({ status: "ready" as const, copy: toCopyOnTheWork(read) }));
}
