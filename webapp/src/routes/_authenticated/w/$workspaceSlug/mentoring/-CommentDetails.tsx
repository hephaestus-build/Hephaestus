import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useId, useState } from "react";

import {
	getMentoringDeliverySummaryQueryKey,
	getReviewFeedbackOptions,
	listMentoringCommentsInfiniteQueryKey,
	recheckFeedbackDeliveryMutation,
	retryFeedbackMutation,
} from "@/api/@tanstack/react-query.gen";
import type { MentoringComment, ReviewFeedbackDetail } from "@/api/types.gen";
import { FeedbackBody } from "@/areas/reviews/admin/practice-reviews/FeedbackBody";
import { feedbackActions } from "@/areas/reviews/vocabulary/feedback-send-defs";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { CopyButton } from "@/components/ui/copy-button";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { problemDetailOf } from "@/lib/problem-detail";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function CommentDetails({
	workspaceSlug,
	row,
}: {
	workspaceSlug: string;
	row: MentoringComment;
}) {
	const [open, setOpen] = useState(false);
	const id = useId();
	const path = { workspaceSlug, feedbackId: row.feedbackId };
	const options = getReviewFeedbackOptions({ path });
	const query = useQuery({ ...options, enabled: open });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const queryClient = useQueryClient();
	const refresh = async (changed: ReviewFeedbackDetail) => {
		await queryClient.cancelQueries({ queryKey: options.queryKey });
		queryClient.setQueryData(options.queryKey, changed);
		void queryClient.invalidateQueries({
			queryKey: getMentoringDeliverySummaryQueryKey({ path: { workspaceSlug } }),
		});
		void queryClient.invalidateQueries({
			queryKey: listMentoringCommentsInfiniteQueryKey({ path: { workspaceSlug } }),
		});
		void query.refetch();
	};
	const recheck = useMutation({
		...recheckFeedbackDeliveryMutation(),
		onSuccess: refresh,
		onError: (error) =>
			toast.error("We could not check delivery", { description: problemDetailOf(error) }),
	});
	const removal = useMutation({
		...retryFeedbackMutation(),
		onSuccess: refresh,
		onError: (error) =>
			toast.error("We could not retry removal", { description: problemDetailOf(error) }),
	});
	const record = query.isError ? undefined : query.data;
	const actions = record && feedbackActions(record);

	return (
		<Collapsible open={open} onOpenChange={setOpen}>
			<CollapsibleTrigger
				render={<Button variant="ghost" size="sm" />}
				aria-label={`Details for ${row.item?.title ?? row.item?.label ?? "this comment"}`}
			>
				Details
			</CollapsibleTrigger>
			<CollapsibleContent className="space-y-3">
				<div aria-labelledby={id} role="region" className="max-w-prose space-y-3 py-2">
					<p className="font-medium" id={id}>
						Comment delivery
					</p>
					{query.isPending && <Skeleton className="h-16 w-56 max-w-full" />}
					{query.isError && (
						<QueryErrorAlert
							title="We could not load comment delivery"
							error={query.error}
							pending={query.isFetching}
							onRetry={() => {
								void query.refetch();
							}}
						/>
					)}
					{record?.copies
						.filter((copy) => copy.id === row.id)
						.map((copy) => (
							<div key={copy.id} className="max-w-prose space-y-1">
								{copy.externalUrl !== null && (
									<InlineLink href={copy.externalUrl} external>
										Open comment on {getProviderLabel(row.item?.provider, "the work")}
									</InlineLink>
								)}
								{copy.body !== null && <FeedbackBody feedback={{ ...record, body: copy.body }} />}
								{copy.lastError !== null && (
									<p className="wrap-anywhere">
										{copy.lastError} <CopyButton value={copy.lastError} />
									</p>
								)}
							</div>
						))}
					{record?.sends.map((send) => (
						<p key={send.feedbackId} className="text-sm text-muted-foreground">
							{send.lastError !== null && (
								<span className="wrap-anywhere">
									{send.lastError} <CopyButton value={send.lastError} />
								</span>
							)}
							{send.state === "PENDING" && (
								<>
									Next attempt <RelativeTime value={send.nextAttemptAt} />
								</>
							)}
						</p>
					))}
					{actions?.checkDelivery === true && (
						<Button
							variant="outline"
							size="sm"
							pending={recheck.isPending}
							data-agent-confirm="Checks whether the comment is on the work."
							onClick={() => recheck.mutate({ path })}
						>
							{recheck.isPending ? "Checking delivery…" : "Check delivery"}
						</Button>
					)}
					{actions?.retryRemoval === true && (
						<Button
							variant="outline"
							size="sm"
							pending={removal.isPending}
							data-agent-confirm="Tries again to remove the withdrawn comment."
							onClick={() => removal.mutate({ path })}
						>
							{removal.isPending ? "Retrying removal…" : "Retry removal"}
						</Button>
					)}
				</div>
			</CollapsibleContent>
		</Collapsible>
	);
}
