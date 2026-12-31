import {
	type Mutation,
	type QueryClient,
	useMutation,
	useMutationState,
	useQueryClient,
} from "@tanstack/react-query";
import { toast } from "@/lib/toast";

import {
	clearOwnFeedbackResponseMutation,
	replaceOwnFeedbackResponseMutation,
} from "@/api/@tanstack/react-query.gen";
import type { FeedbackResponse, FeedbackResponseRequest } from "@/api/types.gen";
import {
	adminsCanReadResponse,
	type FeedbackResponseControls,
	isEmptyFeedbackResponse,
	responseRequestOf,
} from "@/components/practice-vocabulary/feedback-response";
import { filedUnder } from "@/hooks/use-pending-mutation-ids";
import { isProblemType, problemDetailOf } from "@/lib/problem-detail";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";

const FEEDBACK_RESPONSE_WRITE_KEY = ["feedback-response", "write"];

/**
 * What either mutation is handed: a replace carries the response, a clear none. Only this hook
 * files mutations under the key, so these are the variables the cache holds for it.
 */
interface FeedbackResponseWriteVariables {
	path: { feedbackId: string };
	body?: FeedbackResponseRequest;
}

const READS_OF_FEEDBACK_RESPONSES: ReadonlySet<string> = new Set([
	"getOwnPracticePageFeedback",
	"getOwnFeedbackResponse",
	"getOwnPracticeProfileOverview",
	"listOwnGroupReviews",
	"listOwnReviews",
	"getOwnReview",
	"listOwnItemReviews",
	"listOwnResults",
	"getOwnResult",
	// A disagreement can ask to remove the comment, which the copy on the work then shows.
	"getFeedbackCard",
	// A reader who is an admin reads the same response in the review records.
	"getReviewFeedback",
]);

/**
 * The developer's response to a piece of feedback, written from any surface. The endpoint
 * replaces both dimensions at once, so every write carries the complete response that stands with
 * the change applied over it. A write stays pending until the reads that carry the response have
 * refetched, so its buttons show the response being written until the refetch carries it, rather
 * than flicker back to the one they showed before.
 */
export function useFeedbackResponseWrite(workspaceSlug: string): FeedbackResponseControls {
	const queryClient = useQueryClient();
	const written = async () => refreshResponses(queryClient, workspaceSlug);
	const replaceMutation = useMutation({
		...filedUnder(FEEDBACK_RESPONSE_WRITE_KEY, replaceOwnFeedbackResponseMutation()),
		onSuccess: written,
		onError: async (error) => {
			toast.error(problemDetailOf(error, "We could not save your response. Try again."));
			if (isProblemType(error, "changed-since-shown")) {
				await written();
			}
		},
	});
	const clearMutation = useMutation({
		...filedUnder(FEEDBACK_RESPONSE_WRITE_KEY, clearOwnFeedbackResponseMutation()),
		onSuccess: written,
		onError: (error) =>
			toast.error(problemDetailOf(error, "We could not clear your response. Try again.")),
	});
	const pending = useMutationState<
		[string, FeedbackResponseRequest] | undefined,
		Mutation<unknown, Error, FeedbackResponseWriteVariables>
	>({
		filters: { mutationKey: FEEDBACK_RESPONSE_WRITE_KEY, status: "pending" },
		select: ({ state: { variables } }) =>
			variables && [variables.path.feedbackId, variables.body ?? {}],
	});
	// Mutation cache order is oldest-first; the latest write to one feedback record wins.
	const pendingResponses = new Map(pending.filter((entry) => entry !== undefined));
	const responseOf = (feedbackId: string, recorded: FeedbackResponse | undefined) =>
		pendingResponses.get(feedbackId) ?? responseRequestOf(recorded);
	const clear = async (feedbackId: string) =>
		saved(clearMutation.mutateAsync({ path: { workspaceSlug, feedbackId } }));

	return {
		write: async (feedbackId, recorded, change) => {
			const response = { ...responseOf(feedbackId, recorded), ...change };
			if (isEmptyFeedbackResponse(response)) {
				return clear(feedbackId);
			}
			return saved(
				replaceMutation.mutateAsync({
					path: { workspaceSlug, feedbackId },
					// Another tab can change the answer that this page still shows. The server then refuses this one.
					body: {
						...response,
						replacesId: recorded?.id,
						adminsMayRead: adminsCanReadResponse(recorded),
					},
				}),
			);
		},
		clear: (feedbackId) => {
			void clear(feedbackId);
		},
		responseOf,
		pendingResponses,
	};
}

/** Whether the write landed. Its mutation's `onError` already told the reader when it did not. */
async function saved(write: Promise<unknown>): Promise<boolean> {
	try {
		await write;
		return true;
	} catch {
		return false;
	}
}

async function refreshResponses(queryClient: QueryClient, workspaceSlug: string) {
	return invalidateWorkspaceReads(queryClient, workspaceSlug, READS_OF_FEEDBACK_RESPONSES);
}
