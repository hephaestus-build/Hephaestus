import { useMutation, useQueries, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import {
	getOwnFeedbackFlagOptions,
	getOwnFeedbackFlagQueryKey,
	listOwnFeedbackFlagReadersOptions,
	sendOwnFeedbackFlagMutation,
	withdrawOwnFeedbackFlagMutation,
} from "@/api/@tanstack/react-query.gen";
import type { OwnFeedbackFlagState } from "@/api/types.gen";
import type { FeedbackFlagActionProps } from "@/components/practice-vocabulary/FeedbackFlagAction";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";

const STAFF_FLAG_READS = new Set([
	"getReviewResult",
	"getReviewProblem",
	"listReviewResults",
	"listReviewProblems",
]);

const WITHDRAWAL_READS = new Set([
	...STAFF_FLAG_READS,
	"getOwnPracticeProfileOverview",
	"getOwnReview",
	"listOwnReviews",
	"listOwnGroupReviews",
	"listOwnItemReviews",
	"listOwnResults",
	"getOwnResult",
]);

export type FeedbackFlagPropsOf = (feedbackId: string) => FeedbackFlagActionProps | undefined;

export function useOwnFeedbackFlags(
	workspaceSlug: string,
	targets: readonly { id: string; withdrawn?: boolean | null }[],
	onWithdrawn?: (feedbackId: string) => void,
): FeedbackFlagPropsOf {
	const client = useQueryClient();
	const [openId, setOpenId] = useState<string>();
	const [failure, setFailure] = useState<{ id: string; detail: string }>();
	const pathOf = (feedbackId: string) => ({ workspaceSlug, feedbackId });
	const unique = [...new Map(targets.map((target) => [target.id, target])).values()];
	const flags = useQueries({
		queries: unique.map(({ id }) => getOwnFeedbackFlagOptions({ path: pathOf(id) })),
	});
	const current = new Map(
		unique.map((target, index) => [target.id, { target, query: flags[index] }]),
	);
	const readers = useQuery({
		...listOwnFeedbackFlagReadersOptions({ path: pathOf(openId ?? "") }),
		enabled: openId !== undefined,
		staleTime: 0,
		retry: false,
	});

	const send = useMutation({
		...sendOwnFeedbackFlagMutation(),
		onSuccess: async (flag, { path }) => {
			const queryKey = getOwnFeedbackFlagQueryKey({ path });
			await client.cancelQueries({ queryKey });
			client.setQueryData<OwnFeedbackFlagState>(queryKey, { flag });
			setOpenId(undefined);
			await invalidateWorkspaceReads(client, workspaceSlug, STAFF_FLAG_READS);
		},
		onError: async (error, { path }) => {
			setFailure({
				id: path.feedbackId,
				detail: problemDetailOf(error, "We could not send your flag. Try again."),
			});
			if (problemStatusOf(error) === 409 && path.feedbackId === openId) {
				await readers.refetch();
			}
		},
	});
	const withdraw = useMutation({
		...withdrawOwnFeedbackFlagMutation(),
		onSuccess: async (_, { path }) => {
			const queryKey = getOwnFeedbackFlagQueryKey({ path });
			await client.cancelQueries({ queryKey });
			client.setQueryData<OwnFeedbackFlagState>(queryKey, {});
			onWithdrawn?.(path.feedbackId);
			await invalidateWorkspaceReads(client, workspaceSlug, WITHDRAWAL_READS);
		},
		onError: (error, { path }) => {
			setFailure({
				id: path.feedbackId,
				detail: problemDetailOf(error, "We could not withdraw your flag. Try again."),
			});
		},
	});

	const readerPreview = (): FeedbackFlagActionProps["preview"] => {
		if (readers.isFetching) {
			return { status: "loading" };
		}
		switch (readers.status) {
			case "error": {
				return {
					status: "error",
					retry: () => {
						readers.refetch().catch(() => undefined);
					},
				};
			}
			case "success": {
				return { status: "ready", readers: readers.data };
			}
			case "pending": {
				return { status: "loading" };
			}
		}
	};

	return (id) => {
		const entry = current.get(id);
		if (entry === undefined || entry.query?.isError === true) {
			return;
		}
		const open = openId === id;
		return {
			current: entry.query?.data?.flag,
			withdrawn: entry.target.withdrawn === true,
			open,
			pending:
				(send.isPending && send.variables.path.feedbackId === id) ||
				(withdraw.isPending && withdraw.variables.path.feedbackId === id),
			error: failure?.id === id ? failure.detail : undefined,
			preview: open ? readerPreview() : undefined,
			onOpenChange: (next) => {
				setFailure(undefined);
				setOpenId(next ? id : undefined);
			},
			onSend: (note, readerIds) => {
				setFailure(undefined);
				send.mutate({ path: pathOf(id), body: { note, readerIds } });
			},
			onWithdraw: () => {
				setFailure(undefined);
				withdraw.mutate({ path: pathOf(id) });
			},
		};
	};
}
