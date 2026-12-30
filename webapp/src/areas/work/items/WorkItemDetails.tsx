import { HistoryIcon } from "lucide-react";
import { Suspense, type ReactElement, type ReactNode } from "react";
import type { GetWorkItemResponse, VisibleReference } from "@/api/types.gen";
import { useActivityGrammar } from "@/areas/work/activity/activity-grammar";
import { ACTIVITY_KINDS } from "@/areas/work/activity/activity-kind-defs";
import { activityEvent } from "@/areas/work/activity/timeline-events";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS, type Outcome } from "@/components/practice-vocabulary/outcome-defs";
import { OutcomeLegend } from "@/components/practice-vocabulary/OutcomeStrip";
import { Badge } from "@/components/ui/badge";
import { DrawerBody } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Timeline,
	TimelineItem,
	TimelineTitle,
	TimelineTime,
	TimelineDescription,
	TimelineMarker,
	TimelineConnector,
} from "@/components/ui/timeline";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { describeRef, emptyScope, placeName } from "@/integrations/items/ladder";
import { count } from "@/integrations/items/phrasing";
import { usePresentation } from "@/integrations/items/presentation";
import { SourceLabel } from "@/integrations/items/SourceLabel";
import { useArtwork } from "@/integrations/registry";
import { formatDateTime } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import type { PanelState } from "@/lib/panel-state";
import { capitalise, hasText } from "@/lib/text";
import { LinkedWork, type WorkLink } from "./LinkedWork";

interface HistoryEntry {
	kind: string;
	occurredAt: Date;
	actor?: VisibleReference;
	text?: string;
}

export type WorkItemState = PanelState<{
	reference: VisibleReference;
	asOf: Date;
	revision?: string;
	links: WorkLink[];
	history?: readonly HistoryEntry[];
	omitted?: number;
	review?: Pick<NonNullable<GetWorkItemResponse["outcome"]>, "recordedAt" | "counts"> & {
		link: ReactElement;
		results?: readonly {
			resultId: string;
			outcome: Outcome;
			practiceName: string;
			explanation?: string;
		}[];
	};
	discussion?: GetWorkItemResponse["discussion"];
}>;

interface WorkItemDetailsProps {
	state: WorkItemState;
	frame: { back: ReactElement } | { nested: boolean; path: LevelPath; pageLink: ReactElement };
}

function ItemSource({ item }: { item: VisibleReference }) {
	const { origin } = item;
	const { icon: Icon, mark, ink, label } = usePresentation(item);
	const place = placeName(item);
	return (
		<div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-sm">
			<span className="inline-flex items-center gap-1.5">
				{hasText(label) ? (
					<Badge variant="outline" wrap>
						<Icon aria-hidden className={ink} />
						<span className={ink}>{label}</span>
					</Badge>
				) : (
					<Icon aria-hidden size={16} className={ink} />
				)}
				{capitalise(item.noun.one)}
			</span>
			<SourceLabel source={{ ...origin, server: origin.host, mark, connectionId: undefined }} />
			{hasText(place) && <bdi>{place}</bdi>}
		</div>
	);
}

function WorkHistory({
	provider,
	events,
	omitted,
	level,
}: {
	provider: string;
	events: readonly HistoryEntry[];
	omitted: number;
	level: 2 | 3;
}) {
	const grammar = useActivityGrammar(provider);
	const actors = events.flatMap(({ actor }) => (isAvailableReference(actor) ? [actor] : []));
	return (
		<Section title="History" level={level} data-agent-hidden>
			<ItemScope items={actors}>
				<Timeline aria-label="Work history">
					{events.map(({ kind, occurredAt, actor, text }, index) => {
						const code = ACTIVITY_KINDS.find((candidate) => candidate === kind);
						const event = code
							? activityEvent(code, occurredAt, undefined, grammar)
							: grammar.artwork?.activity?.(kind);
						const Icon = event?.icon ?? HistoryIcon;
						const stamp = occurredAt.toISOString();
						return (
							<TimelineItem key={`${stamp}-${kind}-${index}`}>
								<TimelineMarker variant="icon">
									<Icon aria-hidden className={event && "ink" in event ? event.ink : undefined} />
								</TimelineMarker>
								<TimelineConnector />
								<TimelineTitle>
									{event?.label ?? "Activity"}
									{isAvailableReference(actor) && (
										<>
											{" "}
											· <ItemReference to={actor} level="named" quiet interactive={false} />
										</>
									)}
								</TimelineTitle>
								<TimelineTime dateTime={stamp}>{formatDateTime(occurredAt)}</TimelineTime>
								{hasText(text) && (
									<TimelineDescription>
										<span className="wrap-anywhere whitespace-pre-wrap">{text}</span>
									</TimelineDescription>
								)}
							</TimelineItem>
						);
					})}
				</Timeline>
			</ItemScope>
			{omitted > 0 && (
				<p className="text-sm text-muted-foreground">
					{count(omitted, { one: "earlier event", many: "earlier events" })} omitted
				</p>
			)}
		</Section>
	);
}

export function WorkItemDetails({ state, frame }: WorkItemDetailsProps) {
	const item = state.status === "ready" ? state.reference : undefined;
	const Discussion = useArtwork(item?.origin.provider)?.discussion;
	const subject = item && describeRef(item, "named", emptyScope);
	const title = subject?.text ?? "Work";
	let description: ReactNode;
	const drawer = "path" in frame;
	let body: ReactNode;
	switch (state.status) {
		case "loading": {
			body = (
				<LoadingRegion label="Loading work…">
					<div className="grid gap-3">
						<Skeleton className="h-4 w-48 max-w-full" />
						<Skeleton className="h-14 w-full" />
					</div>
				</LoadingRegion>
			);
			break;
		}
		case "error": {
			body = (
				<QueryErrorAlert
					title="We could not load this work"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			);
			break;
		}
		case "ready": {
			description = (
				<div data-agent-hidden className="grid gap-2">
					<ItemSource item={state.reference} />
					<div className="flex flex-wrap items-baseline gap-x-3 gap-y-1 text-xs wrap-anywhere text-muted-foreground">
						{hasText(state.revision) && (
							<span>
								Revision <bdi>{state.revision}</bdi>
							</span>
						)}
						<span>
							As of <time dateTime={state.asOf.toISOString()}>{formatDateTime(state.asOf)}</time>
						</span>
						{subject?.href !== undefined && (
							<InlineLink href={subject.href} external>
								Open in {state.reference.origin.name}
							</InlineLink>
						)}
					</div>
				</div>
			);
			const level = drawer ? 3 : 2;
			const { review, discussion } = state;
			body = (
				<>
					{Discussion && discussion && discussion.messages.length > 0 && (
						<Suspense fallback={null}>
							<Section title="Current discussion" level={level} data-agent-hidden>
								<Discussion discussion={discussion} />
							</Section>
						</Suspense>
					)}
					{state.history && state.history.length > 0 && (
						<WorkHistory
							level={level}
							provider={state.reference.origin.provider}
							events={state.history}
							omitted={state.omitted ?? 0}
						/>
					)}
					{review && (
						<Section
							title="Your latest review"
							level={level}
							description={
								<time dateTime={review.recordedAt.toISOString()}>
									{formatDateTime(review.recordedAt)}
								</time>
							}
							actions={
								<InlineLink render={review.link} tone="action" size="sm">
									Open review
								</InlineLink>
							}
							data-agent-hidden
						>
							<OutcomeLegend
								label="Observations in this review"
								slots={Object.entries(review.counts).map(([key, total]) => ({
									key,
									count: total,
									def: definitionFor(OUTCOME_DEFS, key),
								}))}
							/>
							{review.results && review.results.length > 0 && (
								<ul aria-label="Practice results" className="divide-y text-sm">
									{review.results.map(({ resultId, practiceName, outcome, explanation }) => (
										<li key={resultId} className="grid gap-1 py-3 last:pb-0">
											<div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1">
												<span className="font-medium wrap-anywhere">{practiceName}</span>
												<StatusBadge def={definitionFor(OUTCOME_DEFS, outcome)} />
											</div>
											{hasText(explanation) && (
												<p className="wrap-anywhere whitespace-pre-wrap">{explanation}</p>
											)}
										</li>
									))}
								</ul>
							)}
						</Section>
					)}
					<LinkedWork links={state.links} level={level} />
				</>
			);
		}
	}
	if (drawer) {
		return (
			<>
				<LevelHeader
					current={item ? capitalise(item.noun.one) : "Work"}
					title={<span data-agent-hidden>{title}</span>}
					path={frame.path}
					nested={frame.nested}
					loading={state.status === "loading"}
					description={description}
					aside={
						item && (
							<InlineLink render={frame.pageLink} tone="action" size="sm">
								Open as page
							</InlineLink>
						)
					}
				/>
				<DrawerBody className="flex flex-col gap-6 pt-2">{body}</DrawerBody>
			</>
		);
	}
	return (
		<PageLayout width="reading" data-agent-hidden>
			<PageHeader title={title} description={description} back={frame.back} />
			{body}
		</PageLayout>
	);
}
