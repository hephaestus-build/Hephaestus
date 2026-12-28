import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { useEffect, useState } from "react";

import {
	answerOwnFeedbackMutation,
	getMemberOnboardingOptions,
	getMyHomeActivityQueryKey,
	listMyHomeFeedbackQueryKey,
	markOwnFeedbackSeenMutation,
	rateOwnFeedbackMutation,
	removeOwnFeedbackCommentMutation,
	undoOwnFeedbackAnswerMutation,
} from "@/api/@tanstack/react-query.gen";
import { readOwnFeedbackCard } from "@/api/sdk.gen";
import type {
	HomeFeedback,
	HomeFeedbackList as FeedbackRead,
	PracticePageFeedback,
} from "@/api/types.gen";
import { CopyOnTheWork } from "@/areas/mentor/feedback/CopyOnTheWork";
import { useOwnCopyOnTheWork } from "@/areas/mentor/hooks/use-own-copy-on-the-work";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { reviewLevel } from "@/components/practice-vocabulary/practice-profile-address";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { conversationNotice } from "@/lib/conversation-availability";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import { HomeFeedbackCard } from "./HomeFeedbackCard";

interface HomeFeedbackListProps {
	rows: readonly HomeFeedback[];
	showWorkspace: boolean;
	selected: string | undefined;
	onSelect: (id: string | undefined) => void;
	onDiscuss?: (row: HomeFeedback, label: string) => void;
}

export function HomeFeedbackList({
	rows,
	showWorkspace,
	selected,
	onSelect,
	onDiscuss,
}: HomeFeedbackListProps) {
	const queryClient = useQueryClient();
	const mark = useMutation(markOwnFeedbackSeenMutation()).mutateAsync;

	useEffect(() => {
		const batches = new Map<string, string[]>();
		for (const { workspace, feedback } of rows) {
			if (!feedback.isNew) {
				continue;
			}
			const ids = batches.get(workspace.slug) ?? [];
			ids.push(feedback.id);
			batches.set(workspace.slug, ids);
		}
		if (batches.size === 0) {
			return;
		}
		void Promise.allSettled(
			[...batches].flatMap(([workspaceSlug, ids]) => {
				const writes: Promise<unknown>[] = [];
				for (let start = 0; start < ids.length; start += 25) {
					writes.push(
						mark({ path: { workspaceSlug }, body: { ids: ids.slice(start, start + 25) } }),
					);
				}
				return writes;
			}),
		).then((results) => {
			const confirmed = new Set([...batches.values()].flat());
			if (results.every((result) => result.status === "fulfilled")) {
				void queryClient.invalidateQueries({ queryKey: getMyHomeActivityQueryKey() });
				queryClient.setQueryData<FeedbackRead>(
					listMyHomeFeedbackQueryKey(),
					(current) =>
						current && {
							...current,
							feedback: current.feedback.map((row) =>
								confirmed.has(row.feedback.id)
									? { ...row, feedback: { ...row.feedback, isNew: false } }
									: row,
							),
						},
				);
			}
		});
	}, [rows, mark, queryClient]);

	return (
		<div className="space-y-2">
			{rows.map((row) => (
				<FeedbackCardWithActions
					key={`${row.workspace.slug}/${row.feedback.id}`}
					row={row}
					showWorkspace={showWorkspace}
					open={selected === row.feedback.id}
					onOpen={() => onSelect(selected === row.feedback.id ? undefined : row.feedback.id)}
					onDiscuss={onDiscuss}
				/>
			))}
		</div>
	);
}

function FeedbackCardWithActions({
	row,
	showWorkspace,
	open,
	onOpen,
	onDiscuss,
}: {
	row: HomeFeedback;
	showWorkspace: boolean;
	open: boolean;
	onOpen: () => void;
	onDiscuss: HomeFeedbackListProps["onDiscuss"];
}) {
	const queryClient = useQueryClient();
	const workspaceSlug = row.workspace.slug;
	const feedbackId = row.feedback.id;
	const path = { workspaceSlug, feedbackId };
	const cardKey = ["home-feedback-card", workspaceSlug, feedbackId];
	const detail = useQuery({
		queryKey: cardKey,
		queryFn: async ({ signal }) => {
			const { data } = await readOwnFeedbackCard({ path, signal, throwOnError: true });
			if (data.kind === "COPY_ONLY") {
				throw new Error("This feedback has no card.");
			}
			return data;
		},
		enabled: open,
		staleTime: 0,
		retry: false,
	});
	const card = detail.isError ? undefined : detail.data;
	const onboarding = useQuery({
		...getMemberOnboardingOptions({ path: { workspaceSlug } }),
		enabled: open && onDiscuss !== undefined,
	});
	const answer = useMutation(answerOwnFeedbackMutation());
	const rating = useMutation(rateOwnFeedbackMutation());
	const undo = useMutation(undoOwnFeedbackAnswerMutation());
	const removal = useMutation(removeOwnFeedbackCommentMutation());
	const review = useRequestPracticeReview(workspaceSlug, { showsInline: () => true });
	const [asked, setAsked] = useState(false);
	const [confirming, setConfirming] = useState(false);
	const write = async (result: Promise<PracticePageFeedback["response"]>) => {
		try {
			const response = await result;
			queryClient.setQueryData<PracticePageFeedback>(cardKey, (old) => old && { ...old, response });
			await Promise.all([
				queryClient.invalidateQueries({ queryKey: listMyHomeFeedbackQueryKey() }),
				queryClient.invalidateQueries({ queryKey: cardKey }),
			]);
			return true;
		} catch (error) {
			toast.error(problemDetailOf(error, "We could not save your response. Try again."));
			return false;
		}
	};
	const latest = card?.evidence[0];
	const why = latest && (
		<Button
			variant="ghost"
			size="sm"
			render={
				<Link
					to="/w/$workspaceSlug/practices"
					params={{ workspaceSlug }}
					search={{ view: "yours", ...detailSearch(reviewLevel(latest.reviewId)) }}
				/>
			}
		>
			Why?
		</Button>
	);
	const canDiscuss = onboarding.isSuccess && conversationNotice(onboarding.data) === undefined;
	const discuss = canDiscuss && onDiscuss && card && (
		<Button
			variant="ghost"
			size="sm"
			onClick={() =>
				onDiscuss(row, latest ? `${card.practiceName} · ${latest.item.label}` : card.practiceName)
			}
		>
			Discuss
		</Button>
	);
	let reviewAgain;
	if (latest && review.accepted) {
		reviewAgain = (
			<InlineLink
				render={
					<Link
						to="/w/$workspaceSlug/practices"
						params={{ workspaceSlug }}
						search={{ view: "yours", ...detailSearch(reviewLevel(review.accepted.reviewId)) }}
					/>
				}
			>
				Review requested
			</InlineLink>
		);
	} else if (review.refusal) {
		reviewAgain = (
			<p role="status" className="text-muted-foreground">
				The review request was declined.
			</p>
		);
	} else if (latest) {
		reviewAgain = (
			<Button
				size="sm"
				pending={review.asking !== undefined}
				onClick={() => review.ask(latest.item.id)}
			>
				Review {latest.item.label} again
			</Button>
		);
	}
	const requestRemoval = async () => {
		try {
			await removal.mutateAsync({ path });
			setAsked(true);
		} catch (error) {
			toast.error(problemDetailOf(error, "We could not request removal. Try again."));
		}
	};
	const points = card && card.evidence.length > 0 && (
		<ul aria-label="What the review found" className="divide-y rounded-md border">
			{card.evidence.map(({ item, resultId, reviewId, summary }) => (
				<li key={resultId} className="space-y-1 px-3 py-2">
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/practices"
								params={{ workspaceSlug }}
								search={{ view: "yours", ...detailSearch(reviewLevel(reviewId)) }}
							/>
						}
					>
						{item.label}
					</InlineLink>
					{summary !== null && <p className="text-muted-foreground">{summary}</p>}
				</li>
			))}
		</ul>
	);

	const cleanWork = card && card.cleanWork.length > 0 && (
		<p className="flex flex-wrap gap-1">
			<span>Met on</span>
			{card.cleanWork.map((work) => (
				<InlineLink
					key={work.resultId}
					render={
						<Link
							to="/w/$workspaceSlug/practices"
							params={{ workspaceSlug }}
							search={{ view: "yours", ...detailSearch(reviewLevel(work.reviewId)) }}
						/>
					}
				>
					{work.item.label}
				</InlineLink>
			))}
		</p>
	);
	const copy = card?.copy && (
		<details className="border-t pt-2">
			<summary className="cursor-pointer">Where you got it</summary>
			<HomeCopy workspaceSlug={workspaceSlug} feedbackId={feedbackId} />
			<InlineLink
				render={
					<Link
						to="/settings"
						hash="practice-feedback"
						search={{ chromeWorkspace: workspaceSlug }}
					/>
				}
			>
				Fewer comments?
			</InlineLink>
			<ConfirmDialog
				subject={confirming ? feedbackId : null}
				title={() => "Remove the comment on your work?"}
				description="This removes the whole comment. You cannot bring it back with Undo."
				confirmLabel="Remove the comment"
				onConfirm={() => {
					void requestRemoval();
				}}
				onClose={() => setConfirming(false)}
			/>
			{card.response?.resolution === "DISAGREE" && card.copy.removable && (
				<p className="mt-2">
					{asked ? (
						"Removal requested."
					) : (
						<Button
							variant="outline"
							pending={removal.isPending}
							onClick={() => setConfirming(true)}
						>
							Remove the comment
						</Button>
					)}
				</p>
			)}
		</details>
	);
	return (
		<HomeFeedbackCard
			row={row}
			showWorkspace={showWorkspace}
			open={open}
			onOpen={onOpen}
			state={panelState(detail, (data) => ({ status: "ready" as const, card: data }))}
			pending={answer.isPending || rating.isPending || undo.isPending}
			why={why}
			discuss={discuss}
			reviewAgain={reviewAgain}
			cleanWork={cleanWork}
			points={points}
			copy={copy}
			onAnswer={async (resolution, note) =>
				write(answer.mutateAsync({ path, body: { resolution, note } }))
			}
			onRate={async (usefulness, note) =>
				write(rating.mutateAsync({ path, body: { usefulness, note } }))
			}
			onUndo={
				card?.response?.answerId === undefined
					? undefined
					: () => {
							const answerId = card.response?.answerId;
							if (answerId !== undefined) {
								void write(undo.mutateAsync({ path: { ...path, answerId } }));
							}
						}
			}
		/>
	);
}

function HomeCopy({ workspaceSlug, feedbackId }: { workspaceSlug: string; feedbackId: string }) {
	const state = useOwnCopyOnTheWork(workspaceSlug, feedbackId);
	return state && <CopyOnTheWork state={state} />;
}
