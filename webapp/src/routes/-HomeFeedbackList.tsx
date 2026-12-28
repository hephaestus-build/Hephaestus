import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { useEffect, useState } from "react";

import {
	answerOwnFeedbackMutation,
	getMemberOnboardingOptions,
	getMyHomeActivityQueryKey,
	getOwnGroupStandingsOptions,
	listMyHomeFeedbackQueryKey,
	markOwnFeedbackSeenMutation,
	rateOwnFeedbackMutation,
	removeOwnFeedbackCommentMutation,
	undoOwnFeedbackAnswerMutation,
} from "@/api/@tanstack/react-query.gen";
import { readOwnFeedbackCard } from "@/api/sdk.gen";
import type {
	FeedbackResponse,
	HomeFeedback,
	HomeFeedbackList as FeedbackRead,
	PracticePageCard,
	PracticePageFeedback,
} from "@/api/types.gen";
import { CopyOnTheWork } from "@/areas/mentor/feedback/CopyOnTheWork";
import { toCopyOnlyCard, toFeedbackCard } from "@/areas/mentor/feedback/practice-feedback-cards";
import { useOwnCopyOnTheWork } from "@/areas/mentor/hooks/use-own-copy-on-the-work";
import { groupsOfStandings } from "@/areas/reviews/hooks/use-practice-standings";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { detailSearch, detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import type { FeedbackState } from "@/components/practice-vocabulary/feedback-state-defs";
import type { FeedbackUsefulness } from "@/components/practice-vocabulary/feedback-usefulness-defs";
import {
	FeedbackPoint,
	type FeedbackPointData,
} from "@/components/practice-vocabulary/FeedbackPoint";
import {
	practiceGroupLevel,
	practiceLevel,
	reviewLevel,
} from "@/components/practice-vocabulary/practice-profile-address";
import type {
	PracticeFeedbackCardEntry,
	WorkObservation,
	CopyOnlyFeedbackCardEntry,
} from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { PracticeFeedbackDisclosure } from "@/components/practice-vocabulary/PracticeFeedbackDisclosure";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { conversationNotice } from "@/lib/conversation-availability";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

interface HomeFeedbackListProps {
	rows: readonly HomeFeedback[];
	showWorkspace: boolean;
	selected: string | undefined;
	onSelect: (id: string | undefined) => void;
	onDiscuss?: (row: HomeFeedback, label: string) => void;
	onOpenObservation?: (observationId: string) => void;
}

export function HomeFeedbackList({
	rows,
	showWorkspace,
	selected,
	onSelect,
	onDiscuss,
	onOpenObservation,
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
				const writes: Promise<string[]>[] = [];
				for (let start = 0; start < ids.length; start += 25) {
					const batch = ids.slice(start, start + 25);
					writes.push(mark({ path: { workspaceSlug }, body: { ids: batch } }).then(() => batch));
				}
				return writes;
			}),
		).then((results) => {
			const confirmed = new Set(
				results.flatMap((result) => (result.status === "fulfilled" ? result.value : [])),
			);
			if (confirmed.size > 0) {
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
					onOpenObservation={onOpenObservation}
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
	onOpenObservation,
}: {
	row: HomeFeedback;
	showWorkspace: boolean;
	open: boolean;
	onOpen: () => void;
	onDiscuss: HomeFeedbackListProps["onDiscuss"];
	onOpenObservation: HomeFeedbackListProps["onOpenObservation"];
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
			return data;
		},
		enabled: open,
		staleTime: 0,
		retry: false,
	});
	const words = detail.isError ? undefined : detail.data;
	const card = words?.kind === "COPY_ONLY" ? undefined : words;
	const groupStandings = useQuery({
		...getOwnGroupStandingsOptions({ path: { workspaceSlug } }),
		enabled: open && card?.groupSlug != null,
	});
	const answer = useMutation(answerOwnFeedbackMutation());
	const rating = useMutation(rateOwnFeedbackMutation());
	const undo = useMutation(undoOwnFeedbackAnswerMutation());
	const removal = useMutation(removeOwnFeedbackCommentMutation());
	const [asked, setAsked] = useState(false);
	const [draft, setDraft] = useState<
		{ kind: "disagreement" } | { kind: "comment"; rating: FeedbackUsefulness }
	>();
	const write = async (result: Promise<FeedbackResponse>) => {
		try {
			const response = await result;
			queryClient.setQueryData<PracticePageCard>(cardKey, (old) =>
				old?.kind === "COPY_ONLY" ? old : old && { ...old, response },
			);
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
	const links = useFeedbackReviewLinks({ row, card, open, onDiscuss });
	const details = useFeedbackDetailLinks(workspaceSlug, card);
	const requestRemoval = async () => {
		try {
			await removal.mutateAsync({ path });
			setAsked(true);
		} catch (error) {
			toast.error(problemDetailOf(error, "We could not request removal. Try again."));
		}
	};
	const answerId = card?.response?.answerId;
	const takeBack = () => {
		if (answerId !== undefined) {
			void write(undo.mutateAsync({ path: { ...path, answerId } }));
		}
	};
	const { writable, canDisagree } = responseAccess(card);
	const copyTarget = words?.kind === "COPY_ONLY" ? words.disagreeWith : null;

	return (
		<PracticeFeedbackDisclosure
			disclosure={{
				id: feedbackId,
				headline: row.feedback.headline,
				practice: row.feedback.practice,
				workspace: showWorkspace ? row.workspace.name : undefined,
				state: previewState(row.feedback),
				open,
				onOpenChange: onOpen,
				detail: panelState(detail, (data) => ({
					status: "ready" as const,
					card: mapCard(data, groupStandings.data),
				})),
			}}
			pending={answer.isPending || rating.isPending || undo.isPending || removal.isPending}
			pendingControl={
				rating.isPending || (answer.isPending && draft !== undefined) ? "send" : undefined
			}
			{...links}
			usefulness={draft?.kind === "comment" ? draft.rating : card?.response?.usefulness}
			resolution={card?.response?.resolution}
			openForm={draft?.kind}
			point={
				card === undefined ? undefined : (
					<FeedbackPoint point={feedbackPoint(card, workspaceSlug)} showHeadline={false} />
				)
			}
			copy={
				words?.copy && (
					<FeedbackCopy
						path={path}
						mayRemove={card?.response?.resolution === "DISAGREE" && card.copy?.removable === true}
						requested={asked}
						pending={removal.isPending}
						onRemove={() => {
							void requestRemoval();
						}}
					/>
				)
			}
			onRemoveComments={
				copyTarget === null
					? undefined
					: () => {
							const target = { workspaceSlug, feedbackId: copyTarget };
							void removeFromCopy(async () => {
								await answer.mutateAsync({ path: target, body: { resolution: "DISAGREE" } });
								await removal.mutateAsync({ path: target });
								await detail.refetch();
							});
						}
			}
			{...details}
			onOpenObservation={
				onOpenObservation === undefined
					? details.onOpenObservation
					: ({ observationId }) => onOpenObservation(observationId)
			}
			onResolve={
				writable
					? (resolution) => {
							if (card?.response?.resolution === resolution) {
								takeBack();
							} else {
								void write(answer.mutateAsync({ path, body: { resolution } }));
							}
						}
					: undefined
			}
			onUndoDisagreement={
				card?.response?.resolution === "DISAGREE" && answerId !== undefined ? takeBack : undefined
			}
			onDisagree={canDisagree ? () => setDraft({ kind: "disagreement" }) : undefined}
			onSaveDisagreement={(note, removeComment) => {
				void write(answer.mutateAsync({ path, body: { resolution: "DISAGREE", note } })).then(
					(saved) => {
						if (saved) {
							setDraft(undefined);
							if (removeComment) {
								void requestRemoval();
							}
						}
					},
				);
			}}
			onRate={
				writable ? (usefulness) => setDraft({ kind: "comment", rating: usefulness }) : undefined
			}
			onSaveNote={(note) => {
				if (draft?.kind === "comment") {
					void write(rating.mutateAsync({ path, body: { usefulness: draft.rating, note } })).then(
						(saved) => {
							if (saved) {
								setDraft(undefined);
							}
						},
					);
				}
			}}
			onCancelResponse={() => setDraft(undefined)}
		/>
	);
}

async function removeFromCopy(remove: () => Promise<unknown>) {
	try {
		await remove();
		toast.success("Removal requested.");
	} catch (error) {
		toast.error(problemDetailOf(error, "We could not request removal. Try again."));
	}
}

function responseAccess(card: PracticePageFeedback | undefined) {
	const writable = card?.kind === "FEEDBACK" && !card.withdrawn && card.readAt !== null;
	const canDisagree = writable && (card.closedAt === null || card.closedBy === "DEVELOPER");
	return { writable, canDisagree };
}

function useFeedbackDetailLinks(workspaceSlug: string, card: PracticePageFeedback | undefined) {
	const navigate = useNavigate();
	const evidence = [...(card?.evidence ?? []), ...(card?.cleanWork ?? [])];
	const openPractice = (slug: string) => {
		void navigate({
			to: "/w/$workspaceSlug/practices",
			params: { workspaceSlug },
			search: {
				view: "yours",
				practiceTab: "guide",
				detail: [
					...(card?.groupSlug == null ? [] : [detailStackKey(practiceGroupLevel(card.groupSlug))]),
					detailStackKey(practiceLevel(slug)),
				],
			},
		});
	};
	return {
		onLearnMore: card === undefined ? undefined : () => openPractice(card.practiceSlug),
		onOpenPractice: openPractice,
		onOpenGroup: (slug: string) => {
			void navigate({
				to: "/w/$workspaceSlug/practices",
				params: { workspaceSlug },
				search: { view: "yours", ...detailSearch(practiceGroupLevel(slug)) },
			});
		},
		onOpenObservation: ({ observationId }: WorkObservation) => {
			const observed = evidence.find((piece) => piece.resultId === observationId);
			if (observed !== undefined) {
				void navigate({
					to: "/w/$workspaceSlug/reviews/$reviewId",
					params: { workspaceSlug, reviewId: observed.reviewId },
					search: { result: observed.resultId },
					hash: `result-${observed.resultId}`,
				});
			}
		},
	};
}

function previewState(feedback: HomeFeedback["feedback"]): FeedbackState {
	if (feedback.isNew) {
		return "new";
	}
	return feedback.open ? "open" : "closed";
}

function mapCard(
	data: PracticePageCard,
	groups: Parameters<typeof groupsOfStandings>[0] = [],
): PracticeFeedbackCardEntry | CopyOnlyFeedbackCardEntry {
	return data.kind === "COPY_ONLY"
		? toCopyOnlyCard(data)
		: toFeedbackCard(data, groupsOfStandings(groups));
}

function useFeedbackReviewLinks({
	row,
	card,
	open,
	onDiscuss,
}: {
	row: HomeFeedback;
	card: PracticePageFeedback | undefined;
	open: boolean;
	onDiscuss: HomeFeedbackListProps["onDiscuss"];
}) {
	const workspaceSlug = row.workspace.slug;
	const onboarding = useQuery({
		...getMemberOnboardingOptions({ path: { workspaceSlug } }),
		enabled: open && onDiscuss !== undefined,
	});
	const review = useRequestPracticeReview(workspaceSlug, { showsInline: () => true });
	const latest = card?.evidence[0];
	const why = latest && (
		<Button
			variant="ghost"
			size="sm"
			render={
				<Link
					to="/w/$workspaceSlug/reviews/$reviewId"
					params={{ workspaceSlug, reviewId: latest.reviewId }}
					search={{ result: latest.resultId }}
					hash={`result-${latest.resultId}`}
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
	return {
		why,
		discuss,
		reviewAgain: card?.response?.resolution === "ADDRESSED" ? reviewAgain : undefined,
	};
}

function FeedbackCopy({
	path: { workspaceSlug, feedbackId },
	mayRemove,
	requested,
	pending,
	onRemove,
}: {
	path: { workspaceSlug: string; feedbackId: string };
	mayRemove: boolean;
	requested: boolean;
	pending: boolean;
	onRemove: () => void;
}) {
	const [confirming, setConfirming] = useState(false);
	return (
		<>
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
				onConfirm={onRemove}
				onClose={() => setConfirming(false)}
			/>
			{mayRemove && (
				<p className="mt-2">
					{requested ? (
						"Removal requested."
					) : (
						<Button variant="outline" pending={pending} onClick={() => setConfirming(true)}>
							Remove the comment
						</Button>
					)}
				</p>
			)}
		</>
	);
}

function HomeCopy({ workspaceSlug, feedbackId }: { workspaceSlug: string; feedbackId: string }) {
	const state = useOwnCopyOnTheWork(workspaceSlug, feedbackId);
	return state && <CopyOnTheWork state={state} />;
}

function feedbackPoint(card: PracticePageFeedback, workspaceSlug: string): FeedbackPointData {
	return {
		kind: card.nextStep === null ? "KEEP" : "IMPROVE",
		seen: card.headline,
		why: card.body ?? "",
		next: card.nextStep,
		example: null,
		practiceNames: [card.practiceName],
		places: card.evidence.map(({ item }) => ({
			label: item.title === undefined ? item.label : `${item.label} ${item.title}`,
			quote: null,
			href: `/w/${encodeURIComponent(workspaceSlug)}/work/${encodeURIComponent(item.id)}`,
		})),
	};
}
