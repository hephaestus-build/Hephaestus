import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import {
	getRepositoryReviewHistoryOptions,
	reviewRepositoryMutation,
} from "@/api/@tanstack/react-query.gen";
import { PRACTICE_REVIEW_READS } from "@/areas/reviews/admin/practice-reviews/review-search";
import type {
	RepositoryReviewInput,
	ReviewRepositoryDialogProps,
} from "@/areas/reviews/admin/practice-reviews/ReviewRepositoryDialog";
import { useMonitoredRepositories } from "@/hooks/use-monitored-repositories";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";

/** Review repository on Practice reviews: its dialog, and the review that the last request started. */
export function useReviewRepository(workspaceSlug: string) {
	const queryClient = useQueryClient();
	const [open, setOpen] = useState(false);
	// One key per choice: a retry after a lost answer finds the review it already started.
	const [request, setRequest] = useState<{ input: RepositoryReviewInput; key: string }>();
	const repositories = useMonitoredRepositories(workspaceSlug, open);
	const [chosen, setChosen] = useState<string | null>(null);
	const history = useQuery({
		...getRepositoryReviewHistoryOptions({
			path: { workspaceSlug },
			query: { repositoryItemId: chosen ?? "" },
		}),
		enabled: open && chosen !== null,
		staleTime: 0,
		retry: false,
	});
	const unavailable = history.isError ? "error" : "loading";
	const mutation = useMutation({
		...reviewRepositoryMutation(),
		onSuccess: (_review, { path }) => {
			setOpen(false);
			setRequest(undefined);
			void invalidateWorkspaceReads(queryClient, path.workspaceSlug, PRACTICE_REVIEW_READS);
			toast.success("Review requested");
		},
	});
	const onSubmit = (input: RepositoryReviewInput) => {
		const repeated =
			request?.input.repositoryItemId === input.repositoryItemId &&
			request.input.budgetUsd === input.budgetUsd;
		const key = repeated ? request.key : crypto.randomUUID();
		setRequest({ input, key });
		mutation.mutate({
			path: { workspaceSlug },
			headers: { "Idempotency-Key": key },
			body: input,
		});
	};
	const here = mutation.variables?.path.workspaceSlug === workspaceSlug;
	return {
		onOpen: () => {
			mutation.reset();
			setChosen(null);
			setOpen(true);
		},
		/** Drops the last answer, once the reader asks for another review. */
		forget: mutation.reset,
		startedReviewId: here ? mutation.data?.reviewId : undefined,
		dialog: {
			open,
			repositories,
			chosen,
			onChoose: setChosen,
			history: history.isSuccess ? history.data.lastReview : unavailable,
			pending: mutation.isPending,
			error: mutation.isError
				? problemDetailOf(mutation.error, "We could not start the review. Try again in a moment.")
				: undefined,
			onSubmit,
			onClose: () => setOpen(false),
		} satisfies Omit<ReviewRepositoryDialogProps, "workspaceSlug">,
	};
}
