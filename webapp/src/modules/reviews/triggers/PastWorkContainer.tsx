import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { differenceInCalendarDays } from "date-fns";

import {
	createReviewBatchMutation,
	listReviewBatchesQueryKey,
	updateReviewBatchStatusMutation,
} from "@/api/@tanstack/react-query.gen";
import type { CreateReviewBatchRequest } from "@/api/types.gen";
import { queryLoadState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { reviewBatchesOptions } from "./review-settings-cache";
import { WorkspacePracticeReviewBatch } from "./WorkspacePracticeReviewBatch";

export function PastWorkContainer({ workspaceSlug }: { workspaceSlug: string }) {
	const queryClient = useQueryClient();

	const batchesQuery = useQuery(reviewBatchesOptions(workspaceSlug, "BACKFILL"));

	const invalidate = async () =>
		queryClient.invalidateQueries({
			queryKey: listReviewBatchesQueryKey({ path: { workspaceSlug } }),
		});

	const estimate = useMutation({
		...createReviewBatchMutation(),
		onSuccess: () => {
			void invalidate();
		},
		onError: (error) => {
			toast.error("We could not estimate the cost of this review of past work", {
				description: problemDetailOf(error),
			});
		},
	});

	const updateStatus = useMutation({
		...updateReviewBatchStatusMutation(),
		onSuccess: (batch) => {
			void invalidate();
			if (batch.status === "RUNNING") {
				toast.success("Review of past work running");
			} else if (batch.status === "PAUSED") {
				toast.success("Review of past work paused");
			} else if (batch.status === "CANCELLED") {
				toast.success("Review of past work stopped");
			}
		},
		onError: (error) => {
			void invalidate();
			toast.error("We could not update this review of past work", {
				description: problemDetailOf(error),
			});
		},
	});

	const nextStatus = updateStatus.isPending ? updateStatus.variables.body.status : undefined;
	const change =
		nextStatus === "PAUSED" || nextStatus === "RUNNING" || nextStatus === "CANCELLED"
			? nextStatus
			: undefined;
	return (
		<div className="max-w-3xl">
			<WorkspacePracticeReviewBatch
				batches={batchesQuery.data?.content ?? []}
				totalBatches={batchesQuery.data?.totalElements ?? 0}
				load={queryLoadState(batchesQuery)}
				pending={estimate.isPending ? "estimate" : change}
				onEstimate={(request: CreateReviewBatchRequest) => {
					// The form ends its window at the time of the click. A retry must send the original window too.
					const previous = estimate.variables;
					if (
						estimate.isError &&
						previous?.path.workspaceSlug === workspaceSlug &&
						previous.body.itemKind === request.itemKind &&
						differenceInCalendarDays(previous.body.to, previous.body.from) ===
							differenceInCalendarDays(request.to, request.from)
					) {
						estimate.mutate(previous);
						return;
					}
					estimate.mutate({
						path: { workspaceSlug },
						body: request,
						headers: { "Idempotency-Key": crypto.randomUUID() },
					});
				}}
				onChangeStatus={(batch, status) =>
					updateStatus.mutate({
						path: { workspaceSlug, batchId: batch.id },
						body: { status },
						headers: { "If-Match": batch.etag },
					})
				}
			/>
		</div>
	);
}
