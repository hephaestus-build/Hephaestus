import {
	type Mutation,
	type QueryClient,
	useMutation,
	useMutationState,
	useQueryClient,
} from "@tanstack/react-query";
import { toast } from "@/lib/toast";

import {
	getMyHomeActivityQueryKey,
	listMyHomeFeedbackQueryKey,
	listMyHomeFeedbackInfiniteQueryKey,
} from "@/api/@tanstack/react-query.gen";
import {
	answerOwnFeedback,
	clearOwnFeedbackRating,
	rateOwnFeedback,
	removeOwnFeedbackComment,
	undoOwnFeedbackAnswer,
} from "@/api/sdk.gen";
import type { FeedbackResponse } from "@/api/types.gen";
import {
	type FeedbackResponseControls,
	type FeedbackResponseRequest,
	responseRequestOf,
} from "@/components/practice-vocabulary/feedback-response";
import { problemDetailOf } from "@/lib/problem-detail";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";

const FEEDBACK_RESPONSE_WRITE_KEY = ["feedback-response", "write"];

interface FeedbackResponseWriteVariables {
	path: { workspaceSlug: string; feedbackId: string };
	answerId?: string;
	previous: FeedbackResponseRequest;
	next: FeedbackResponseRequest;
}

const READS_OF_FEEDBACK_RESPONSES: ReadonlySet<string> = new Set([
	"getOwnPracticePageFeedback",
	"getOwnPracticeProfileOverview",
	"listOwnGroupReviews",
	"listOwnReviews",
	"getOwnReview",
	"listOwnItemReviews",
	"listOwnResults",
	"getOwnResult",
	// A disagreement can ask to remove the comment, which the copy on the work then shows.
	"getFeedbackCard",
]);

async function writeResponse({ path, answerId, previous, next }: FeedbackResponseWriteVariables) {
	const options = { path, throwOnError: true } as const;
	if (previous.resolution !== next.resolution || previous.comment !== next.comment) {
		if (next.resolution !== undefined) {
			await answerOwnFeedback({
				...options,
				body: { resolution: next.resolution, note: next.comment },
			});
		} else if (answerId !== undefined) {
			await undoOwnFeedbackAnswer({ ...options, path: { ...path, answerId } });
		}
	}
	if (previous.usefulness !== next.usefulness || previous.ratingNote !== next.ratingNote) {
		if (next.usefulness === undefined) {
			await clearOwnFeedbackRating(options);
		} else {
			await rateOwnFeedback({
				...options,
				body: { usefulness: next.usefulness, note: next.ratingNote },
			});
		}
	}
	if (next.removeComment === true) {
		await removeOwnFeedbackComment(options);
	}
}

/** Keeps the response pending until the reads that carry it have refetched. */
export function useFeedbackResponseWrite(workspaceSlug: string): FeedbackResponseControls {
	const queryClient = useQueryClient();
	const { mutateAsync } = useMutation({
		mutationKey: FEEDBACK_RESPONSE_WRITE_KEY,
		mutationFn: writeResponse,
		onSettled: async () => refreshFeedbackResponses(queryClient, workspaceSlug),
		onError: (error) =>
			toast.error(problemDetailOf(error, "We could not save your response. Try again.")),
	});
	const pending = useMutationState<
		[string, FeedbackResponseRequest] | undefined,
		Mutation<unknown, Error, FeedbackResponseWriteVariables>
	>({
		filters: { mutationKey: FEEDBACK_RESPONSE_WRITE_KEY, status: "pending" },
		select: ({ state: { variables } }) =>
			variables?.path.workspaceSlug === workspaceSlug
				? [variables.path.feedbackId, variables.next]
				: undefined,
	});
	// Mutation cache order is oldest-first; the latest write to one feedback record wins.
	const pendingResponses = new Map(pending.filter((entry) => entry !== undefined));
	const responseOf = (feedbackId: string, recorded: FeedbackResponse | undefined) =>
		pendingResponses.get(feedbackId) ?? responseRequestOf(recorded);
	const write: FeedbackResponseControls["write"] = async (feedbackId, recorded, change) => {
		const previous = responseOf(feedbackId, recorded);
		const next = { ...previous, removeComment: undefined, ...change };
		return saved(
			mutateAsync({
				path: { workspaceSlug, feedbackId },
				answerId: recorded?.answerId,
				previous,
				next,
			}),
		);
	};

	return {
		write,
		clear: (feedbackId, recorded) => {
			void write(feedbackId, recorded, {
				resolution: undefined,
				comment: undefined,
				usefulness: undefined,
				ratingNote: undefined,
			});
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

export async function refreshFeedbackResponses(queryClient: QueryClient, workspaceSlug: string) {
	await Promise.all([
		invalidateWorkspaceReads(queryClient, workspaceSlug, READS_OF_FEEDBACK_RESPONSES),
		queryClient.invalidateQueries({ queryKey: listMyHomeFeedbackQueryKey() }),
		queryClient.invalidateQueries({ queryKey: listMyHomeFeedbackInfiniteQueryKey() }),
		queryClient.invalidateQueries({ queryKey: getMyHomeActivityQueryKey() }),
	]);
}
