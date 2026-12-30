import { Suspense, type ReactElement, type ReactNode } from "react";
import type { GetWorkItemResponse, VisibleReference, WorkItem, WorkResult } from "@/api/types.gen";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { OutcomeLegend } from "@/components/practice-vocabulary/OutcomeStrip";
import { Badge } from "@/components/ui/badge";
import { CopyButton } from "@/components/ui/copy-button";
import { DrawerBody } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { describeRef, emptyScope, placeName } from "@/integrations/items/ladder";
import { usePresentation } from "@/integrations/items/presentation";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { useWorkReference } from "@/integrations/items/work-reference";
import { byProvider, useArtwork } from "@/integrations/registry";
import { formatDateTime, formatTime, formatDate } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import type { PanelState } from "@/lib/panel-state";
import { capitalise, hasText } from "@/lib/text";
import { LinkedWork, type WorkLink } from "./LinkedWork";

export type WorkItemState = PanelState<{
	reference: VisibleReference;
	asOf: Date;
	revision?: string;
	links: WorkLink[];
	content?: ReactElement;
	work?: WorkItem;
	history?: ReactElement;
	review?: Pick<
		NonNullable<GetWorkItemResponse["outcome"]>,
		"recordedAt" | "counts" | "reviewedPerson"
	> & {
		link: ReactElement;
		results?: readonly (WorkResult & { evidence?: ReactElement })[];
	};
	discussionActors?: readonly VisibleReference[];
	discussion?: GetWorkItemResponse["discussion"];
}>;

interface WorkItemDetailsProps {
	state: WorkItemState;
	frame: { back: ReactElement } | { nested: boolean; path: LevelPath; pageLink: ReactElement };
}

function ItemSource({ item, work }: { item: VisibleReference; work?: WorkItem }) {
	const reference = useWorkReference(work ? { ...work, reference: item } : { reference: item });

	const {
		icon: Icon,
		mark: Mark,
		ink,
		label,
	} = usePresentation(isAvailableReference(reference) ? reference : item);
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
			{Mark && <Mark size={16} aria-hidden />}
			{hasText(place) && (
				<ProviderLink href={isAvailableReference(item.place) ? item.place.url : undefined}>
					<bdi>{place}</bdi>
				</ProviderLink>
			)}
		</div>
	);
}

export function WorkItemDetails({ state, frame }: WorkItemDetailsProps) {
	const item = state.status === "ready" ? state.reference : undefined;
	const Discussion = useArtwork(item?.origin.provider)?.discussion;
	const subject = item && describeRef(item, "named", emptyScope);
	const title = subject?.text ?? "Work";
	const tool = item && byProvider.get(item.origin.provider);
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
			const { revision, reference } = state;
			const commit =
				reference.kind === "scm.pull_request" &&
				revision !== undefined &&
				/^[a-f0-9]{7,64}$/iu.test(revision);
			description = (
				<div data-agent-hidden className="grid gap-2">
					<ItemSource item={state.reference} work={state.work} />
					<div className="flex flex-wrap items-baseline gap-x-3 gap-y-1 text-xs wrap-anywhere text-muted-foreground">
						{commit && (
							<span className="inline-flex items-center gap-1">
								Commit <code>{revision.slice(0, 7)}</code>
								<CopyButton value={revision} aria-label="Copy commit hash" />
							</span>
						)}
						{reference.kind === "docs.document" && hasText(revision) && (
							<span>
								Revision <bdi>{revision}</bdi>
							</span>
						)}
						<span>
							As of{" "}
							<time title={formatDateTime(state.asOf)} dateTime={state.asOf.toISOString()}>
								{formatDate(state.asOf)}, {formatTime(state.asOf)}
							</time>
						</span>
						{subject?.href !== undefined && (
							<ProviderLink href={subject.href} explicit>
								Open in {tool?.openIn?.(reference.kind) ?? reference.origin.name}
							</ProviderLink>
						)}
					</div>
				</div>
			);
			const level = drawer ? 3 : 2;
			const { review, discussion } = state;
			body = (
				<>
					{review && (
						<Section
							title={
								review.reviewedPerson
									? `Review of ${review.reviewedPerson.displayName}’s work`
									: "Your latest review"
							}
							level={level}
							description={
								<time
									title={formatDateTime(review.recordedAt)}
									dateTime={review.recordedAt.toISOString()}
								>
									{formatDate(review.recordedAt)}, {formatTime(review.recordedAt)}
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
									{review.results.map(
										({ resultId, practiceName, outcome, explanation, evidence }) => (
											<li key={resultId} className="grid gap-1 py-3 last:pb-0">
												<div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1">
													<span className="font-medium wrap-anywhere">{practiceName}</span>
													<StatusBadge def={definitionFor(OUTCOME_DEFS, outcome)} />
												</div>
												{hasText(explanation) && (
													<p className="wrap-anywhere whitespace-pre-wrap">{explanation}</p>
												)}
												{evidence}
											</li>
										),
									)}
								</ul>
							)}
						</Section>
					)}
					{state.content && (
						<Suspense fallback={<Skeleton className="h-16 w-full" />}>{state.content}</Suspense>
					)}
					{Discussion && discussion && discussion.messages.length > 0 && (
						<Suspense fallback={null}>
							<Section title="Current discussion" level={level} data-agent-hidden>
								<Discussion discussion={discussion} actors={state.discussionActors} />
							</Section>
						</Suspense>
					)}
					{state.history && (
						<Section title="History" level={level} data-agent-hidden>
							{state.history}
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
