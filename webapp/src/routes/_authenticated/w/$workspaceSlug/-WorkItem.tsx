import { useQuery, useQueries } from "@tanstack/react-query";
import { lazyRouteComponent, useLocation, useNavigate } from "@tanstack/react-router";
import { Suspense, useEffect } from "react";

import { getOwnResultOptions, getWorkItemOptions } from "@/api/@tanstack/react-query.gen";
import type { GetWorkItemResponse, WorkResult, VisibleReference } from "@/api/types.gen";
import { chooseSubject, openSubject, subjectAt } from "@/areas/mentoring/lib/question-subject";
import { ProblemList } from "@/areas/reviews/practice-problems/ProblemList";
import { WorkHistory } from "@/areas/work/activity/WorkHistory";
import { WorkItemDetails, type WorkItemState } from "@/areas/work/items/WorkItemDetails";
import { PageBack } from "@/components/patterns/details/PageBack";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { WorkLink } from "@/components/patterns/details/WorkLink";
import { claimCurrentnessNote } from "@/components/practice-vocabulary/claim-currentness";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { useConversationAnswers } from "@/hooks/use-conversation-in-navigation";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { additionalEvidence, CitationEvidence } from "@/integrations/citations/CitationEvidence";
import type { Artwork, OwnItem } from "@/integrations/define-integration";
import { type Arrival, AskAboutPart } from "@/integrations/items/ArrivalTarget";
import { partLabel } from "@/integrations/items/item-part";
import { refKey, refText } from "@/integrations/items/ladder";
import { LevelLoading } from "@/integrations/levels/LevelStates";
import { typeOfReference, useArtwork } from "@/integrations/registry";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";
import { entryLabel } from "@/lib/navigation-labels";
import { panelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { isOwnItem, useOpenedItem } from "./-opened-item";
import { PersonalFeedback } from "./-PersonalFeedback";

/** Only an admin can open the review history. */
const WorkReviewRead = lazyRouteComponent(
	async () => import("./admin/practices/reviews/-PracticeReviewDrawer"),
	"WorkReviewRead",
);

const relationLabels = new Map([
	["PARENT", "Part of"],
	["CHILD", "Includes"],
	["CLOSES", "Closes"],
	["CLOSED_BY", "Closed by"],
]);

/** A tool with its own read brings its content. Another tool draws it from the shared answer. */
function contentOf(
	opened: GetWorkItemResponse | OwnItem,
	artwork: Artwork | undefined,
	level: 2 | 3,
) {
	return isOwnItem(opened) ? opened.detail(level) : artwork?.workDetail?.(opened, level);
}

export function WorkItem({
	workspaceSlug,
	itemId,
	type,
	panel = false,
	part,
	at,
	partLink,
}: {
	workspaceSlug: string;
	itemId: string;
	/** The type of the item as the tools name it, where the address has it. It names the tool that reads the item. */
	type?: string;
	panel?: boolean;
	part?: string;
	at?: Arrival;
	partLink?: (anchor: string) => React.ReactElement;
}) {
	const hash = useLocation({
		select: (location) => (location.maskedLocation ?? location).hash,
	});
	const target = workTarget(hash);
	const selected = part ?? target.part;
	const feedback = hash === "feedback";
	const { chromeWorkspace, isAdmin, error } = useWorkspaceAccess();
	const query = useOpenedItem(workspaceSlug, itemId, type);
	const artwork = useArtwork(query.data?.item.reference.origin.provider);
	const requestReview = query.data?.actions?.find(({ kind }) => kind === "REQUEST_REVIEW");
	const {
		name: workName,
		partIn,
		revision: seen,
	} = subjectIn(query.isSuccess && query.isFetchedAfterMount ? query.data : undefined, selected);
	useEffect(
		() =>
			workName === undefined
				? undefined
				: openSubject(workspaceSlug, {
						about: subjectAt(itemId, { part: partIn, revision: seen }),
						label: workName,
					}),
		[workspaceSlug, itemId, partIn, seen, workName],
	);
	const navigate = useNavigate();
	const canAsk = useConversationAnswers();
	const askAboutPart = (anchor: string) => {
		chooseSubject(workspaceSlug, {
			about: subjectAt(itemId, { part: anchor, revision: seen }),
			label: ["a comment", workName].filter(hasText).join(" on "),
		});
		void navigate({ to: "/w/$workspaceSlug/conversation", params: { workspaceSlug } });
	};
	// A closing reference identifies the issue but may omit its state. Closing a
	// request does not imply the issue was closed.
	const peers =
		query.isSuccess && query.isFetchedAfterMount
			? query.data.relations.filter(
					({ kind, item }) =>
						kind === "CLOSES" &&
						isAvailableReference(item.reference) &&
						!item.reference.state &&
						item.reference.origin.provider === query.data.item.reference.origin.provider &&
						item.reference.origin.sourceKey === query.data.item.reference.origin.sourceKey,
				)
			: [];
	const linked = useQueries({
		queries: peers.map(({ item }) => ({
			...getWorkItemOptions({ path: { workspaceSlug, itemId: item.id } }),
			retry: false,
			staleTime: 0,
			gcTime: 0,
		})),
	});
	function linkedReference(peer: { id: string; reference: VisibleReference }) {
		const match = linked[peers.findIndex(({ item }) => item.id === peer.id)];
		if (
			match?.isSuccess !== true ||
			match.isFetching ||
			match.data.item.id !== peer.id ||
			!isAvailableReference(match.data.item.reference) ||
			refKey(match.data.item.reference) !== refKey(peer.reference)
		) {
			return peer.reference;
		}
		const work = artwork?.workDetail?.(match.data, 2)?.work;
		if (
			!work ||
			!isAvailableReference(work.reference) ||
			refKey(work.reference) !== refKey(peer.reference)
		) {
			return peer.reference;
		}
		const signal = artwork.state?.(peer.reference.kind, work.state);
		return signal
			? { ...peer.reference, state: { code: work.state, name: signal.label } }
			: peer.reference;
	}
	const pageLink = (id: string, itemType?: string) => (
		<WorkLink workspaceSlug={workspaceSlug} itemId={id} itemType={itemType} />
	);
	const state = panelState(query, (opened): WorkItemState => {
		// A timeline actor or linked issue can keep an earlier detail in the cache.
		if (!query.isFetchedAfterMount) {
			return { status: "loading" };
		}
		const { item, asOf, revision, relations, outcome, history, omitted, results } = opened;
		const discussion = isOwnItem(opened) ? undefined : opened.discussion;
		const native = isAvailableReference(item.reference)
			? contentOf(opened, artwork, panel ? 3 : 2)
			: undefined;
		const ref = native?.work?.reference;
		const matches =
			!native?.work ||
			(isAvailableReference(ref) &&
				ref.origin.provider === item.reference.origin.provider &&
				refKey(ref) === refKey(item.reference));
		return {
			...(matches ? native : undefined),
			history:
				history.length > 0 || native?.historyDetails ? (
					<WorkHistory
						provider={item.reference.origin.provider}
						events={history}
						discussions={matches ? native?.discussions : undefined}
						historyDetails={native?.historyDetails}
						omitted={omitted}
					/>
				) : undefined,
			status: "ready",
			reviews:
				isAdmin &&
				!error &&
				chromeWorkspace?.workspaceSlug === workspaceSlug &&
				chromeWorkspace.practicesEnabled &&
				isAvailableReference(item.reference) &&
				item.id === itemId ? (
					<Collapsible
						id="reviews"
						key={hash === "reviews" ? "linked" : "closed"}
						defaultOpen={hash === "reviews"}
					>
						<h2>
							<CollapsibleSummary>Review history and requests</CollapsibleSummary>
						</h2>
						<CollapsibleContent>
							<Suspense fallback={<LevelLoading label="Loading reviews…" />}>
								<WorkReviewRead
									workspaceSlug={workspaceSlug}
									itemId={itemId}
									requestReview={requestReview}
								/>
							</Suspense>
						</CollapsibleContent>
					</Collapsible>
				) : undefined,
			feedback:
				feedback || (outcome && !outcome.reviewedPerson) ? (
					<Collapsible id="feedback" key={feedback ? "linked" : "closed"} defaultOpen={feedback}>
						<CollapsibleSummary>Your feedback on this work</CollapsibleSummary>
						<CollapsibleContent>
							<PersonalFeedback workspaceSlug={workspaceSlug} itemId={itemId} />
						</CollapsibleContent>
					</Collapsible>
				) : undefined,
			reference: item.reference,
			asOf,
			discussionActors: discussion
				? history.flatMap(({ actor }) =>
						isAvailableReference(actor) &&
						actor.kind === "person" &&
						actor.origin.provider === item.reference.origin.provider &&
						actor.origin.sourceKey === item.reference.origin.sourceKey
							? [actor]
							: [],
					)
				: undefined,
			revision: matches && native?.shownCommit === revision ? undefined : (revision ?? undefined),
			discussion,
			review: outcome
				? {
						recordedAt: outcome.recordedAt,
						counts: outcome.counts,
						reviewedPerson: outcome.reviewedPerson,
						results: outcome.reviewedPerson
							? undefined
							: results
									?.filter((result) => outcome.resultIds.includes(result.resultId))
									.map((result) => ({
										...result,
										evidence: (
											<ObservationEvidence
												workspaceSlug={workspaceSlug}
												result={result}
												reviewId={outcome.reviewId}
												itemId={item.id}
												reference={item.reference}
											/>
										),
									})),
						link: (
							<ReviewLink
								workspaceSlug={workspaceSlug}
								reviewId={outcome.reviewId}
								view={outcome.reviewedPerson ? "workspace" : undefined}
							/>
						),
					}
				: undefined,
			links: relations.flatMap(({ kind, item: peer }) => {
				const { place } = item.reference;
				if (
					kind === "PARENT" &&
					peer.kind === "scm.repository" &&
					isVisibleReference(place) &&
					refKey(place) === refKey(peer.reference)
				) {
					return [];
				}
				const label = relationLabels.get(kind);
				return label !== undefined && isVisibleReference(peer.reference)
					? [
							{
								label,
								reference: linkedReference(peer),
								link: pageLink(peer.id, typeOfReference(peer.reference)),
							},
						]
					: [];
			}),
		};
	});
	return (
		<AskAboutPart value={canAsk ? askAboutPart : undefined}>
			<WorkItemDetails
				state={state}
				at={at ?? target.at}
				part={selected}
				itemLink={pageLink}
				partLink={
					partLink ??
					((anchor) => (
						<WorkLink
							workspaceSlug={workspaceSlug}
							itemId={itemId}
							itemType={type}
							hash={encodeURI(anchor).replaceAll("#", "%23")}
						/>
					))
				}
				frame={
					panel
						? "panel"
						: {
								back: (
									<PageBack
										parent={
											selected === undefined
												? {
														path: `/w/${encodeURIComponent(workspaceSlug)}/work`,
														name: entryLabel("activity"),
													}
												: {
														path: `/w/${encodeURIComponent(workspaceSlug)}/work/items/${encodeURIComponent(itemId)}`,
														search: type === undefined ? undefined : { type },
														name: state.status === "ready" ? state.reference.noun.one : "item",
													}
										}
									/>
								),
							}
				}
			/>
		</AskAboutPart>
	);
}

function ObservationEvidence({
	workspaceSlug,
	reviewId,
	itemId,
	reference,
	result,
}: {
	workspaceSlug: string;
	reviewId: string;
	itemId: string;
	reference: VisibleReference;
	result: WorkResult;
}) {
	const options = getOwnResultOptions({ path: { workspaceSlug, resultId: result.resultId } });
	const query = useQuery({ ...options, retry: false, staleTime: 0, gcTime: 0 });
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const record = query.data;
	const explanation = hasText(result.explanation) && (
		<p className="wrap-anywhere whitespace-pre-wrap">{result.explanation}</p>
	);
	if (
		!query.isSuccess ||
		query.isFetching ||
		!record ||
		record.id !== result.resultId ||
		record.reviewId !== reviewId ||
		record.outcome !== result.outcome ||
		record.item.id !== itemId ||
		!isAvailableReference(record.item.reference) ||
		refKey(record.item.reference) !== refKey(reference)
	) {
		return explanation;
	}
	let note = claimCurrentnessNote(record);
	if (record.currentness === "STALE") {
		note = "This observation is out of date.";
	}
	const problems = record.problems.filter((problem) => problem.resultId === result.resultId);
	const { explanationAt, ...passages } = additionalEvidence(
		record.evidence?.citations ?? [],
		problems,
	);
	return (
		<div className="grid min-w-0 gap-2 wrap-anywhere">
			{explanationAt === undefined && explanation}
			{hasText(note) && <p className="text-xs text-muted-foreground">{note}</p>}
			{problems.length > 0 && (
				<ProblemList
					problems={problems}
					numbered={problems.length > 1}
					originalSuggestion={record.currentness !== "CURRENT" || record.markedIncorrectAt != null}
					evidence={(problem, suggestion) => (
						<CitationEvidence
							reference={reference}
							resultId={result.resultId}
							problemId={problem.id}
							citations={problem.citations}
						>
							{explanationAt === "problem" &&
								result.explanation !== problem.explanation &&
								explanation}
							{suggestion}
						</CitationEvidence>
					)}
				/>
			)}
			<CitationEvidence reference={reference} resultId={result.resultId} {...passages}>
				{explanationAt === "result" && explanation}
			</CitationEvidence>
		</div>
	);
}

/** How a question names the open work. A part that the tool does not find here is not named. */
function subjectIn(
	detail: GetWorkItemResponse | OwnItem | undefined,
	selected: string | undefined,
) {
	const reference = detail?.item.reference;
	if (!detail || !isAvailableReference(reference)) {
		return {};
	}
	const part = hasText(selected) ? partLabel(selected, detail) : null;
	return {
		name: [refText(reference, "named"), part].filter(hasText).join(" · "),
		partIn: hasText(part) ? selected : undefined,
		revision: detail.revision,
	};
}

/** The router decodes words in a fragment, but preserves escaped separators and percent signs. */
function workTarget(hash: string): { part?: string; at?: Arrival } {
	if (!/^(?:file|section|sticky|message|passage|at):/u.test(hash)) {
		return {};
	}
	let anchor;
	try {
		anchor = decodeURIComponent(hash);
	} catch {
		return { part: "" };
	}
	if (!anchor.startsWith("at:")) {
		return { part: anchor };
	}
	const separator = anchor.indexOf(":", 3);
	const part = anchor.slice(3, separator);
	const id = anchor.slice(separator + 1);
	if (
		separator > 3 &&
		id.trim() &&
		(part === "COMMENT" || part === "DESCRIPTION" || part === "PASSAGE" || part === "MESSAGE")
	) {
		return { at: { part, id } };
	}
	return {};
}
