import { Link } from "@tanstack/react-router";
import type { ReactNode } from "react";
import { definitionFor } from "@/components/patterns/status/status-def";

import type { ItemEvent, ItemFact, ItemRef, ReviewRef } from "@/api/types.gen";
import { RefusalFixLink } from "@/areas/reviews/practice-trace/RefusalFixLink";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { SectionStack } from "@/components/patterns/page/SectionStack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	ITEM_EVENT_FOUND_BY,
	itemEventReasonSentence,
	ITEM_EVENT_STATE_DEFS,
} from "@/components/practice-vocabulary/item-event-defs";
import { REVIEW_ORIGIN_DEFS } from "@/components/practice-vocabulary/review-origin-defs";
import {
	shownReviewStatusDef,
	REVIEW_STATUS_DEFS,
} from "@/components/practice-vocabulary/review-status-defs";
import { DrawerBody, DrawerFooter } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { DotSeparator } from "@/components/ui/separator";
import { formatDateTime } from "@/lib/dates";
import { itemKindLabel, itemName } from "@/lib/item-kinds";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { levelFoldKey } from "./level-folds";
import { LevelBodySkeleton } from "./LevelBodySkeleton";
import {
	type SheetEvent,
	SheetHistory,
	SheetSection,
	SheetStatusLine,
	SheetTechnical,
} from "./RecordSheet";
import { RequestReviewAction } from "./RequestReviewAction";
import { itemLevel, reviewLevel } from "./review-levels";
import { ReviewItemLink } from "./ReviewItem";
import { ReviewLevelHeader } from "./ReviewLevelHeader";
import { WorkReviewList, type WorkReviewListProps } from "./WorkReviewList";

const NO_REVIEWS: readonly ReviewRef[] = [];

export interface WorkLevelProps {
	workspaceSlug: string;
	nested?: boolean;
	path: LevelPath;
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
	const factsFailed = factsState?.status === "error";
	const eventsFailed = eventsState?.status === "error";
	const header = (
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
									render={<DetailStackLink entry={reviewLevel(latestReview.id)} single />}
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
			title={item && (item.title ?? item.label)}
			description={item && <ReviewItemLink item={item} />}
		/>
	);
	if (state.status !== "ready" || item === undefined) {
		return (
			<>
				{header}
				<DrawerBody className="flex flex-col gap-8 pt-2">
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
				</DrawerBody>
			</>
		);
	}
	const history: SheetEvent[] = [
		...reviews.map((review) => reviewEvent(review)),
		...events.map((event) => itemEvent(event, eventLabel, workspaceSlug)),
		...(item.removedAt === undefined
			? []
			: [{ key: "removed", at: item.removedAt, title: "Removed from the provider" }]),
	];
	return (
		<>
			{header}
			<DrawerBody className="flex flex-col gap-8 pt-2">
				{requestOutcome}
				<SectionStack>
					<SheetSection
						part="what"
						foldKey={factsFailed ? undefined : levelFoldKey("work", "what")}
					>
						<DescriptionList variant="grid">
							<DescriptionListRow label="Work">
								<InlineLink
									render={
										<Link
											to="/w/$workspaceSlug/work/$itemId"
											params={{ workspaceSlug, itemId: item.id }}
										/>
									}
								>
									Open work and review history
								</InlineLink>
							</DescriptionListRow>
							<DescriptionListRow label="Kind">
								{itemKindLabel(item.kind, 1, item.provider)}
							</DescriptionListRow>
							{hasText(item.container) && !item.label.includes(item.container) && (
								<DescriptionListRow label="Where">{item.container}</DescriptionListRow>
							)}
							{hasText(item.path) && (
								<DescriptionListRow label="Path">
									<code className="break-all">{item.path}</code>
								</DescriptionListRow>
							)}
							{hasText(item.parentId) && (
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
					<SheetSection
						part="details"
						title="Reviews"
						foldKey={reviewList.status === "error" ? undefined : levelFoldKey("work", "reviews")}
						description="Open a review to see its results and the comments based on them."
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
			</DrawerBody>
			{onRequestReview !== undefined && (
				<DrawerFooter>
					<RequestReviewAction
						label="Request review"
						request={{
							work: itemName(item),
							onRequest: onRequestReview,
							requesting,
							blocked: requestBlocked,
						}}
					/>
				</DrawerFooter>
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
	return hasText(fact.url) ? (
		<InlineLink href={fact.url} external className="break-all">
			{value}
		</InlineLink>
	) : (
		<span className="break-words">{value}</span>
	);
}

export function itemEvent(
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

function reviewEvent(review: ReviewRef): SheetEvent {
	return {
		key: `review:${review.id}`,
		at: review.createdAt,
		title: (
			<InlineLink render={<DetailStackLink entry={reviewLevel(review.id)} single />}>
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
