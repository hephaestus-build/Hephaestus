import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { useEffect, useState, useRef } from "react";
import {
	Select,
	SelectTrigger,
	SelectValue,
	SelectContent,
	requireSelection,
} from "@/components/ui/select";

import {
	answerOwnFeedbackMutation,
	clearOwnFeedbackRatingMutation,
	getMemberOnboardingOptions,
	getWorkOptionsOptions,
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
	FeedbackResolution,
	HomeFeedback,
	PracticePageCard,
	PracticePageFeedback,
} from "@/api/types.gen";
import { CopyOnTheWork } from "@/areas/mentor/feedback/CopyOnTheWork";
import { toCopyOnlyCard, toFeedbackCard } from "@/areas/mentor/feedback/practice-feedback-cards";
import { PracticePatternLine } from "@/areas/mentor/feedback/PracticePatternLine";
import { SavedFeedbackResponse } from "@/areas/mentor/feedback/SavedFeedbackResponse";
import type { HomeFeedbackRead } from "@/areas/mentor/hooks/home-feedback-options";
import { refreshFeedbackResponses } from "@/areas/mentor/hooks/use-feedback-response-write";
import { useOwnCopyOnTheWork } from "@/areas/mentor/hooks/use-own-copy-on-the-work";
import { disagreeAndRemoveCopy } from "@/areas/mentor/lib/remove-copy-on-work";
import { groupsOfStandings } from "@/areas/reviews/hooks/use-practice-standings";
import { useRequestPracticeReview } from "@/areas/reviews/hooks/use-request-practice-review";
import { detailSearch, detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import type { FeedbackState } from "@/components/practice-vocabulary/feedback-state-defs";
import type { FeedbackUsefulness } from "@/components/practice-vocabulary/feedback-usefulness-defs";
import { itemEventReasonSentence } from "@/components/practice-vocabulary/item-event-defs";
import {
	practiceGroupLevel,
	practiceLevel,
	reviewLevel,
} from "@/components/practice-vocabulary/practice-profile-address";
import type {
	CopyOnlyFeedbackCardEntry,
	FeedbackRatingProps,
	PracticeFeedbackCardEntry,
	PracticeFeedbackCardProps,
	WorkObservation,
} from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { PracticeFeedbackDisclosure } from "@/components/practice-vocabulary/PracticeFeedbackDisclosure";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { conversationNotice } from "@/lib/conversation-availability";
import { itemName } from "@/lib/item-kinds";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import { WorkOptionsContext } from "@/lib/work-provider-context";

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
	const displayed = useRef(new Set<string>());

	useEffect(() => {
		const batches = new Map<string, string[]>();
		for (const { workspace, feedback } of rows) {
			if (!feedback.open || !feedback.isNew || displayed.current.has(feedback.id)) {
				continue;
			}
			displayed.current.add(feedback.id);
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
			for (const id of [...batches.values()].flat()) {
				if (!confirmed.has(id)) {
					displayed.current.delete(id);
				}
			}
			if (confirmed.size > 0) {
				void queryClient.invalidateQueries({ queryKey: getMyHomeActivityQueryKey() });
				queryClient.setQueryData<HomeFeedbackRead>(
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
	const workspaceSlug = row.workspace.slug;
	const feedbackId = row.feedback.id;
	let statusDetail: string | undefined;
	if (row.feedback.closedState === "WORK_FINISHED") {
		statusDetail = "Work finished";
	} else if (row.feedback.closedState === "REMOVED") {
		statusDetail = "Comment removed";
	}
	const [newOnArrival] = useState(row.feedback.isNew);
	const path = { workspaceSlug, feedbackId };
	const cardKey = feedbackCardKey(path);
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
	const copyTarget = words?.kind === "COPY_ONLY" ? words.disagreeWith : null;
	const writing = useFeedbackResponse(path, card);
	const { workOptions, ...links } = useFeedbackReviewLinks({ row, card, open, onDiscuss });
	const details = useFeedbackDetailLinks(workspaceSlug, card);

	return (
		<WorkOptionsContext value={workOptions}>
			<PracticeFeedbackDisclosure
				disclosure={{
					id: feedbackId,
					headline: card?.headline ?? row.feedback.headline,
					practice: row.feedback.practice,
					workspace: showWorkspace ? row.workspace.name : undefined,
					preparedAt: row.feedback.preparedAt,
					progress: row.feedback.pattern && <PracticePatternLine pattern={row.feedback.pattern} />,
					statusDetail,
					state: previewState(row.feedback, newOnArrival),
					open,
					onOpenChange: onOpen,
					detail: panelState(detail, (data) => ({
						status: "ready" as const,
						card: mapCard(data, row.feedback.workItemId !== undefined, groupStandings.data),
					})),
				}}
				{...links}
				{...writing.controls}
				responseDetails={writing.responseDetails}
				copy={
					words?.copy && (
						<FeedbackCopy
							path={path}
							mayRemove={card?.response?.resolution === "DISAGREE" && card.copy?.removable === true}
							requested={writing.asked}
							pending={writing.removalPending}
							onRemove={() => {
								void writing.requestRemoval();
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
									await writing.removeCopyAt(target);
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
			/>
		</WorkOptionsContext>
	);
}

interface ResponsePath {
	workspaceSlug: string;
	feedbackId: string;
}

function feedbackCardKey({ workspaceSlug, feedbackId }: ResponsePath) {
	return ["home-feedback-card", workspaceSlug, feedbackId];
}

function useFeedbackResponse(path: ResponsePath, card: PracticePageFeedback | undefined) {
	const queryClient = useQueryClient();
	const cardKey = feedbackCardKey(path);
	const answer = useMutation(answerOwnFeedbackMutation());
	const rating = useMutation(rateOwnFeedbackMutation());
	const clearRating = useMutation(clearOwnFeedbackRatingMutation());
	const undo = useMutation(undoOwnFeedbackAnswerMutation());
	const removal = useMutation(removeOwnFeedbackCommentMutation());
	const copyRemoval = useMutation({ mutationFn: disagreeAndRemoveCopy });
	const [asked, setAsked] = useState(false);
	const [draft, setDraft] = useState<
		| { kind: "disagreement" }
		| { kind: "comment"; rating: FeedbackUsefulness }
		| { kind: "answer"; resolution: FeedbackResolution }
		| { kind: "rating"; rating: FeedbackUsefulness }
	>();
	const write = async (result: Promise<FeedbackResponse>) => {
		try {
			const response = await result;
			queryClient.setQueryData<PracticePageCard>(cardKey, (old) =>
				old?.kind === "COPY_ONLY" ? old : old && { ...old, response },
			);
			await Promise.all([
				refreshFeedbackResponses(queryClient, path.workspaceSlug),
				queryClient.invalidateQueries({ queryKey: cardKey }),
			]);
			return true;
		} catch (error) {
			toast.error(problemDetailOf(error, "We could not save your response. Try again."));
			return false;
		}
	};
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
	const response = card?.response ?? undefined;
	const pending =
		answer.isPending ||
		rating.isPending ||
		clearRating.isPending ||
		undo.isPending ||
		removal.isPending ||
		copyRemoval.isPending;
	const rate = (usefulness: FeedbackUsefulness) => {
		if (response?.usefulness === usefulness) {
			setDraft(undefined);
			void write(clearRating.mutateAsync({ path }));
			return;
		}
		setDraft({ kind: "comment", rating: usefulness });
		void write(rating.mutateAsync({ path, body: { usefulness } }));
	};

	const cancel = () => setDraft(undefined);
	const resolve = (resolution: FeedbackResolution) => {
		if (response?.resolution === resolution) {
			cancel();
			takeBack();
			return;
		}
		setDraft({ kind: "answer", resolution });
	};
	const saveAnswer = async (resolution: FeedbackResolution, note: string) => {
		const saved = await write(answer.mutateAsync({ path, body: { resolution, note } }));
		if (saved) {
			cancel();
		}
		return saved;
	};
	const saveRatingNote = async (usefulness: FeedbackUsefulness, note: string) => {
		if (await write(rating.mutateAsync({ path, body: { usefulness, note } }))) {
			cancel();
		}
	};
	const controls = {
		pending,
		pendingControl:
			rating.isPending || (answer.isPending && draft !== undefined) ? "send" : undefined,
		usefulness: draft?.kind === "comment" ? draft.rating : response?.usefulness,
		resolution: response?.resolution,
		openForm: draft?.kind === "comment" || draft?.kind === "disagreement" ? draft.kind : undefined,
		onResolve: writable ? resolve : undefined,
		onUndoDisagreement:
			response?.resolution === "DISAGREE" && answerId !== undefined ? takeBack : undefined,
		onDisagree: canDisagree ? () => setDraft({ kind: "disagreement" }) : undefined,
		onSaveDisagreement: (note, removeComment) => {
			void saveAnswer("DISAGREE", note).then((saved) => {
				if (saved && removeComment) {
					void requestRemoval();
				}
			});
		},
		onRate: writable ? rate : undefined,
		onSaveNote: (note) => {
			if (draft?.kind === "comment") {
				void saveRatingNote(draft.rating, note);
			}
		},
		onCancelResponse: cancel,
	} satisfies FeedbackRatingProps & Pick<PracticeFeedbackCardProps, "onUndoDisagreement">;
	const canEditNotes = writable && draft === undefined;
	const answerDraft = draft?.kind === "answer" ? draft.resolution : undefined;
	const responseDetails = (response !== undefined || answerDraft !== undefined) && (
		<SavedFeedbackResponse
			response={response ?? {}}
			pending={pending}
			answerDraft={answerDraft}
			editRating={draft?.kind === "rating"}
			onEditAnswer={
				canEditNotes ? (resolution) => setDraft({ kind: "answer", resolution }) : undefined
			}
			onEditRating={
				canEditNotes ? (usefulness) => setDraft({ kind: "rating", rating: usefulness }) : undefined
			}
			onCancel={cancel}
			onSave={(note) => {
				if (draft?.kind === "answer") {
					void saveAnswer(draft.resolution, note);
				} else if (draft?.kind === "rating") {
					void saveRatingNote(draft.rating, note);
				}
			}}
		/>
	);
	return {
		controls,
		responseDetails,
		asked,
		removalPending: removal.isPending,
		requestRemoval,
		removeCopyAt: copyRemoval.mutateAsync,
	};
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
	const writable =
		card?.kind === "FEEDBACK" &&
		!card.withdrawn &&
		card.copy?.state !== "REMOVED" &&
		card.readAt !== null;
	const canDisagree = writable && (card.closedAt === null || card.closedBy === "DEVELOPER");
	return { writable, canDisagree };
}

function useFeedbackDetailLinks(workspaceSlug: string, card: PracticePageFeedback | undefined) {
	const navigate = useNavigate();
	const evidence = [...(card?.evidence ?? []), ...(card?.cleanWork ?? [])];
	const practiceDetail = (slug: string) => [
		...(card?.groupSlug == null ? [] : [detailStackKey(practiceGroupLevel(card.groupSlug))]),
		detailStackKey(practiceLevel(slug)),
	];
	const openPractice = (slug: string) => {
		void navigate({
			to: "/w/$workspaceSlug/practices",
			params: { workspaceSlug },
			search: {
				view: "yours",
				practiceTab: "guide",
				detail: practiceDetail(slug),
			},
		});
	};
	const openResult = (
		result: Pick<PracticePageFeedback["evidence"][number], "reviewId" | "resultId">,
	) => {
		if (card !== undefined) {
			void navigate({
				to: "/w/$workspaceSlug/practices",
				params: { workspaceSlug },
				search: observationSearch(card.practiceSlug, result),
			});
		}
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
				openResult(observed);
			}
		},
	};
}

function previewState(
	feedback: HomeFeedback["feedback"],
	newOnArrival: boolean,
): FeedbackState | undefined {
	if (feedback.practiceSlug === "") {
		return undefined;
	}
	switch (feedback.closedState) {
		case "COPY_ONLY": {
			return undefined;
		}
		case "WITHDRAWN": {
			return "withdrawn";
		}
		case "RESOLVED": {
			return "resolved";
		}
		case "MARKED": {
			return "marked";
		}
		case "CLOSED": {
			return "closed";
		}
		case "REMOVED": {
			return "closed";
		}
		case "WORK_FINISHED": {
			return "closed";
		}
		case undefined: {
			break;
		}
	}
	if (feedback.open && (feedback.isNew || newOnArrival)) {
		return "new";
	}
	return feedback.open ? "open" : "closed";
}

export function observationSearch(
	practiceSlug: string,
	observed: Pick<PracticePageFeedback["evidence"][number], "reviewId" | "resultId">,
) {
	return {
		view: "yours" as const,
		detail: [
			detailStackKey(reviewLevel(observed.reviewId)),
			detailStackKey(practiceLevel(practiceSlug)),
		],
		practiceTab: "results" as const,
		observation: observed.resultId,
	};
}

function mapCard(
	data: PracticePageCard,
	onWork: boolean,
	groups: Parameters<typeof groupsOfStandings>[0] = [],
): PracticeFeedbackCardEntry | CopyOnlyFeedbackCardEntry {
	return data.kind === "COPY_ONLY"
		? toCopyOnlyCard(data)
		: { ...toFeedbackCard(data, groupsOfStandings(groups)), onWork };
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
	const review = useRequestPracticeReview(workspaceSlug, { showsInline: () => open });
	const evidence = [...(card?.evidence ?? [])].sort(
		(a, b) => b.recordedAt.getTime() - a.recordedAt.getTime(),
	);
	const latest = evidence[0];
	const options = useQuery({
		...getWorkOptionsOptions({ path: { workspaceSlug } }),
		enabled: open && latest !== undefined,
		retry: false,
		gcTime: 0,
	});
	const workOptions = options.isSuccess ? options.data.kinds : [];
	const choices = new Map(
		evidence
			.filter(
				({ item }) =>
					item.removedAt === undefined &&
					workOptions.some(
						(option) =>
							option.kind === item.kind &&
							option.roles.length > 0 &&
							(item.provider === undefined || item.provider === option.provider),
					),
			)
			.map(({ item }) => [item.id, item]),
	);
	const [chosen, setChosen] = useState<string>();
	const target =
		(chosen === undefined ? undefined : choices.get(chosen)) ?? choices.values().next().value;
	const why = card && latest && (
		<Button
			variant="ghost"
			size="sm"
			render={
				<Link
					to="/w/$workspaceSlug/practices"
					params={{ workspaceSlug }}
					search={observationSearch(card.practiceSlug, latest)}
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
	const reason = review.refusal?.outcome.reason;
	const reviewAgain = target && (
		<div className="flex min-w-0 flex-wrap items-center gap-2 text-sm">
			{choices.size > 1 && (
				<Select
					items={[...choices.values()].map((item) => ({
						value: item.id,
						label: [itemName(item), item.title, item.container].filter(hasText).join(" · "),
					}))}
					value={target.id}
					disabled={review.asking !== undefined}
					onValueChange={requireSelection<string>(setChosen)}
				>
					<SelectTrigger aria-label="Work to review again" size="sm">
						<SelectValue />
					</SelectTrigger>
					<SelectContent aria-label="Work to review again" />
				</Select>
			)}
			{review.accepted?.itemId === target.id ? (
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
			) : (
				<Button
					size="sm"
					pending={review.asking !== undefined}
					onClick={() => review.ask(target.id)}
				>
					{choices.size > 1 ? "Review again" : `Review ${target.label} again`}
				</Button>
			)}
			{review.refusal?.itemId === target.id && (
				<p role="status" className="text-muted-foreground">
					{reason === undefined
						? "The review request was declined."
						: itemEventReasonSentence(reason)}
				</p>
			)}
		</div>
	);
	return {
		workOptions,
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
