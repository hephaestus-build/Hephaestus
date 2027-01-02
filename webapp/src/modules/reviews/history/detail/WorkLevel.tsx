import type { ReactNode } from "react";
import { ReviewLink } from "@/components/patterns/details/ReviewLink";
import { definitionFor } from "@/components/patterns/status/status-def";
import { isAvailableReference, isVisibleReference } from "@/domain/navigation/reference-visibility";
import { address } from "@/lib/external-address";

import type { ItemEvent, ItemFact, ItemRef, ReviewRef } from "@/api/types.gen";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { SectionStack } from "@/components/patterns/page/SectionStack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { DrawerBody, DrawerFooter } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { DotSeparator } from "@/components/ui/separator";
import {
	ITEM_EVENT_FOUND_BY,
	itemEventReasonSentence,
	ITEM_EVENT_STATE_DEFS,
} from "@/domain/learning/item-event-defs";
import { REVIEW_ORIGIN_DEFS } from "@/domain/reviews/review-origin-defs";
import { shownReviewStatusDef, REVIEW_STATUS_DEFS } from "@/domain/reviews/review-status-defs";
import { formatDateTime } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { capitalise, hasText } from "@/lib/text";
import { RefusalFixLink } from "@/modules/reviews/requests/RefusalFixLink";

import { LevelBodySkeleton } from "@/components/patterns/details/drawer/LevelBodySkeleton";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { ItemReference } from "@/domain/items/ItemReference";
import { itemLevel } from "@/modules/reviews/history/review-levels";
import { levelFoldKey } from "@/modules/reviews/history/shared/level-folds";
import {
	type SheetEvent,
	SheetHistory,
	SheetSection,
	SheetStatusLine,
	SheetTechnical,
} from "@/modules/reviews/history/shared/RecordSheet";
import { ReviewLevelHeader } from "@/modules/reviews/history/shared/ReviewLevelHeader";
import {
	REQUEST_BLOCKED,
	RequestReviewAction,
} from "@/modules/reviews/requests/RequestReviewAction";
import { WorkReviewList, type WorkReviewListProps } from "./WorkReviewList";

const NO_REVIEWS: readonly ReviewRef[] = [];

export interface WorkLevelProps {
	workspaceSlug: string;
	nested?: boolean;
	path?: LevelPath;
	item: PanelState<{ item: ItemRef }>;
	/** Absent where the reader cannot read the work's events: the sheet then has no history. */
	events?: PanelState<{ events: ItemEvent[] }>;
	/** The reviews in the history of the work, newest first. */
	reviews?: readonly ReviewRef[];
	/** The reviews that the Reviews tab lists for this work, with what each one observed. */
	reviewList: WorkReviewListProps["reviews"];
	eventLabel: (name: string) => string;
	facts?: PanelState<{ facts: ItemFact[] }>;
	onRequestReview?: () => void;
	requesting?: boolean;
	requestBlocked?: string;
	/**
	 * The answer to the last ask, drawn by the route: why it started nothing, or the way to the review
	 * it created.
	 */
	requestOutcome?: ReactNode;
}

export function WorkLevel({
	workspaceSlug,
	nested,
	path,
	item: state,
	events: eventsState,
	reviews = NO_REVIEWS,
	reviewList,
	eventLabel,
	facts: factsState,
	onRequestReview,
	requesting = false,
	requestBlocked,
	requestOutcome,
}: WorkLevelProps) {
	const item = state.status === "ready" ? state.item : undefined;
	const events = eventsState?.status === "ready" ? eventsState.events : [];
	const latest = latestEvent(events);
	const latestReview = reviews[0];

	const eventsFailed = eventsState?.status === "error";
	const Body = path === undefined ? "div" : DrawerBody;
	const Footer = path === undefined ? "div" : DrawerFooter;
	const header = path !== undefined && (
		<ReviewLevelHeader
			nested={nested}
			path={path}
			kind="item"
			loading={state.status === "loading"}
			chips={
				<div className="flex flex-col gap-2">
					{state.status === "ready" && latestReview !== undefined && (
						<SheetStatusLine
							status={
								<StatusBadge
									def={shownReviewStatusDef(
										REVIEW_STATUS_DEFS,
										latestReview.status,
										null,
										latestReview.feedbackAfterReview,
									)}
								/>
							}
							flag={<StatusBadge def={definitionFor(REVIEW_ORIGIN_DEFS, latestReview.origin)} />}
							figure={
								<InlineLink
									render={
										<ReviewLink
											workspaceSlug={workspaceSlug}
											reviewId={latestReview.id}
											view="workspace"
										/>
									}
								>
									Open review
								</InlineLink>
							}
							at={{
								label:
									latestReview.completedAt === undefined ? "review created" : "review completed",
								date: latestReview.completedAt ?? latestReview.createdAt,
							}}
						/>
					)}
					{latest && (
						<SheetStatusLine
							status={<StatusBadge def={definitionFor(ITEM_EVENT_STATE_DEFS, latest.state)} />}
							figure={eventsFigure(events)}
							at={{ label: "latest event", date: latest.occurredAt }}
						/>
					)}
				</div>
			}
			title={item && <ItemReference to={item.reference} level="rich" />}
		/>
	);
	if (state.status !== "ready" || item === undefined) {
		return (
			<>
				{header}
				<Body className="flex flex-col gap-8 pt-2">
					{state.status === "error" ? (
						<>
							{/* A read that fails after an ask still leaves its answer, and the way to its review. */}
							{requestOutcome}
							<QueryErrorAlert
								error={state.error}
								title="We could not load this work"
								pending={state.pending}
								onRetry={state.onRetry}
							/>
						</>
					) : (
						<LevelBodySkeleton />
					)}
				</Body>
			</>
		);
	}
	const { reference } = item;
	const history: SheetEvent[] = [
		...reviews.map((review) => reviewEvent(review, workspaceSlug)),
		...events.map((event) => itemEvent(event, eventLabel, workspaceSlug)),
		...(item.removedAt === undefined
			? []
			: [{ key: "removed", at: item.removedAt, title: "Removed from the provider" }]),
	];
	return (
		<>
			{header}
			<Body className="flex flex-col gap-8 pt-2">
				{requestOutcome}
				<SectionStack>
					<WorkFacts standalone={path !== undefined} item={item} factsState={factsState} />
					<SheetSection
						part="details"
						title="Reviews"
						foldKey={reviewList.status === "error" ? undefined : levelFoldKey("work", "reviews")}
						description="Open a review to see what it observed and which comments came from it."
					>
						<WorkReviewList
							workspaceSlug={workspaceSlug}
							itemId={item.id}
							reviews={reviewList}
							inOtherReviews={reviews.some((review) => review.item.id !== item.id)}
						/>
					</SheetSection>
					{eventsState !== undefined && (
						<SheetSection
							part="state"
							foldKey={eventsFailed ? undefined : levelFoldKey("work", "state")}
							description="Reviews and recorded events for this work."
						>
							{eventsState.status === "loading" && <LevelBodySkeleton />}
							{eventsState.status === "error" && (
								<QueryErrorAlert
									error={eventsState.error}
									title="We could not load the events on this work"
									pending={eventsState.pending}
									onRetry={eventsState.onRetry}
								/>
							)}
							{eventsState.status === "ready" &&
								(history.length === 0 ? (
									<p className="text-sm text-muted-foreground">
										No event was recorded on this work.
									</p>
								) : (
									<SheetHistory events={history} />
								))}
						</SheetSection>
					)}
					<SheetTechnical
						foldKey={levelFoldKey("work", "technical")}
						facts={[
							{ label: "Work ID", value: <code>{item.id}</code>, copy: item.id },
							{ label: "Kind", value: <code>{item.kind}</code> },
							{
								label: "Latest version",
								value: hasText(latest?.itemVersion) ? <code>{latest.itemVersion}</code> : "—",
								copy: latest?.itemVersion ?? undefined,
							},
						]}
					/>
				</SectionStack>
			</Body>
			{onRequestReview !== undefined && (
				<Footer>
					<RequestReviewAction
						label="Request review"
						request={{
							onRequest: onRequestReview,
							requesting,
							blocked: isAvailableReference(reference) ? requestBlocked : REQUEST_BLOCKED.noWork,
						}}
					/>
				</Footer>
			)}
		</>
	);
}

function latestEvent(events: readonly ItemEvent[]): ItemEvent | undefined {
	let latest: ItemEvent | undefined;
	for (const event of events) {
		if (latest === undefined || event.occurredAt > latest.occurredAt) {
			latest = event;
		}
	}
	return latest;
}

function eventsFigure(events: readonly ItemEvent[]): string {
	const count = events.length === 1 ? "1 event" : `${events.length} events`;
	// The same test as the state badge, so the header cannot contradict itself. A migrated event can
	// have started a review that it no longer links to.
	const started = events.filter((event) => event.state === "STARTED").length;
	return `${count}, ${started === 0 ? "none" : String(started)} started a review`;
}

function FactValue({ fact }: { fact: ItemFact }) {
	const value = hasText(fact.value) ? fact.value : "None";
	const href = address(fact.url ?? undefined)?.href;
	return href === undefined ? (
		<span className="break-words">{value}</span>
	) : (
		<InlineLink href={href} external className="break-all">
			{value}
		</InlineLink>
	);
}

function itemEvent(
	event: ItemEvent,
	eventLabel: (name: string) => string,
	workspaceSlug: string,
): SheetEvent {
	const foundBy = ITEM_EVENT_FOUND_BY[event.foundBy];
	return {
		key: event.id,
		at: event.occurredAt,
		title: eventLabel(event.name),
		detail: (
			<>
				<span className="block">
					<span title={foundBy.description}>{foundBy.label}</span>
					<DotSeparator inline />
					{definitionFor(ITEM_EVENT_STATE_DEFS, event.state).label}
				</span>
				{event.retryAt != null && (
					<span className="block">
						Next check due{" "}
						<time dateTime={event.retryAt.toISOString()}>{formatDateTime(event.retryAt)}</time>
					</span>
				)}
				{event.reason !== null && (
					<span className="block">
						<span>{itemEventReasonSentence(event.reason, "event")} </span>
						<RefusalFixLink workspaceSlug={workspaceSlug} reason={event.reason} />
					</span>
				)}
			</>
		),
	};
}

function reviewEvent(review: ReviewRef, workspaceSlug: string): SheetEvent {
	return {
		key: `review:${review.id}`,
		at: review.createdAt,
		title: (
			<InlineLink
				render={<ReviewLink workspaceSlug={workspaceSlug} reviewId={review.id} view="workspace" />}
			>
				{definitionFor(REVIEW_ORIGIN_DEFS, review.origin).label} review
			</InlineLink>
		),
		detail: (
			<>
				Current status:{" "}
				<StatusBadge
					def={shownReviewStatusDef(
						REVIEW_STATUS_DEFS,
						review.status,
						null,
						review.feedbackAfterReview,
					)}
				/>
			</>
		),
	};
}

function WorkLocation({ reference }: { reference: ItemRef["reference"] }) {
	if (!isVisibleReference(reference)) {
		return null;
	}
	return (
		<>
			{" "}
			<DescriptionListRow label="Kind">{capitalise(reference.noun.one)}</DescriptionListRow>
			{reference.place && (
				<DescriptionListRow label="Where">
					<ItemReference to={reference.place} level="named" />
				</DescriptionListRow>
			)}
			{(reference.place === undefined || isVisibleReference(reference.place)) &&
				hasText(reference.path) && (
					<DescriptionListRow label="Path">
						<code className="break-all">{reference.path}</code>
					</DescriptionListRow>
				)}
		</>
	);
}

function WorkFacts({
	standalone,
	item,
	factsState,
}: {
	standalone: boolean;
	item: ItemRef;
	factsState: WorkLevelProps["facts"];
}) {
	const factsFailed = factsState?.status === "error";
	if (
		!standalone &&
		!factsFailed &&
		(factsState?.status !== "ready" || factsState.facts.length === 0)
	) {
		return null;
	}
	const { reference } = item;
	return (
		<SheetSection part="what" foldKey={factsFailed ? undefined : levelFoldKey("work", "what")}>
			<DescriptionList variant="grid">
				{standalone && <WorkLocation reference={reference} />}
				{standalone && hasText(item.parentId) && (
					<DescriptionListRow label="Part of">
						<InlineLink render={<DetailStackLink entry={itemLevel(item.parentId)} single />}>
							Open the work it belongs to
						</InlineLink>
					</DescriptionListRow>
				)}
				{factsState?.status === "ready" &&
					factsState.facts.map((fact) => (
						<DescriptionListRow key={fact.name} label={fact.name}>
							<FactValue fact={fact} />
						</DescriptionListRow>
					))}
			</DescriptionList>
			{factsFailed && (
				<QueryErrorAlert
					error={factsState.error}
					title="We could not load what the provider reports about this work"
					pending={factsState.pending}
					onRetry={factsState.onRetry}
				/>
			)}
		</SheetSection>
	);
}
