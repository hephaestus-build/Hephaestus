import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import {
	listOwnFeedbackFlagReadersOptions,
	sendOwnFeedbackFlagMutation,
	withdrawOwnFeedbackFlagMutation,
} from "@/api/@tanstack/react-query.gen";
import type { OwnFeedbackFlag } from "@/api/types.gen";
import type { FeedbackFlagActionProps } from "@/components/practice-vocabulary/FeedbackFlagAction";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";

const STAFF_FLAG_READS = new Set([
	"getReviewResult",
	"getReviewProblem",
	"listReviewResults",
	"listReviewProblems",
]);

// The reads whose feedback carries the developer's own flag.
const OWN_FLAG_READS = new Set([
	"getOwnPracticePageFeedback",
	"listOwnItemReviews",
	"listOwnReviews",
]);

const WITHDRAWAL_READS = new Set([
	...STAFF_FLAG_READS,
	...OWN_FLAG_READS,
	"getOwnPracticeProfileOverview",
	"getOwnReview",
	"listOwnReviews",
	"listOwnGroupReviews",
	"listOwnItemReviews",
	"listOwnResults",
	"getOwnResult",
]);

export type FeedbackFlagPropsOf = (feedbackId: string) => FeedbackFlagActionProps | undefined;

/**
 * The flag action of each piece of the developer's feedback. Each piece carries its active flag in the read that lists
 * it, so the page sends no read per piece. A send or a withdrawal shows at once and then refreshes those reads.
 */
export function useOwnFeedbackFlags(
	workspaceSlug: string,
	targets: readonly { id: string; withdrawn?: boolean | null; flag?: OwnFeedbackFlag | null }[],
	onWithdrawn?: (feedbackId: string) => void,
): FeedbackFlagPropsOf {
	const client = useQueryClient();
	const [openId, setOpenId] = useState<string>();
	const [failure, setFailure] = useState<{ id: string; detail: string }>();
	// What this page last sent or withdrew, until the refreshed reads carry it.
	const [changed, setChanged] = useState<ReadonlyMap<string, OwnFeedbackFlag | null>>(new Map());
	const pathOf = (feedbackId: string) => ({ workspaceSlug, feedbackId });
	const current = new Map(targets.map((target) => [target.id, target]));
	const change = (feedbackId: string, flag: OwnFeedbackFlag | null) =>
		setChanged((previous) => new Map(previous).set(feedbackId, flag));
	const readers = useQuery({
		...listOwnFeedbackFlagReadersOptions({ path: pathOf(openId ?? "") }),
		enabled: openId !== undefined,
		staleTime: 0,
		retry: false,
	});

	const send = useMutation({
		...sendOwnFeedbackFlagMutation(),
		onSuccess: async (flag, { path }) => {
			change(path.feedbackId, flag);
			setOpenId(undefined);
			await invalidateWorkspaceReads(
				client,
				workspaceSlug,
				new Set([...STAFF_FLAG_READS, ...OWN_FLAG_READS]),
			);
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
			change(path.feedbackId, null);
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
		const target = current.get(id);
		if (target === undefined) {
			return;
		}
		const open = openId === id;
		return {
			current: (changed.has(id) ? changed.get(id) : target.flag) ?? undefined,
			withdrawn: target.withdrawn === true,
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
