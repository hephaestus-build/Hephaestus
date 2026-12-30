import { Suspense, type ReactElement, type ReactNode } from "react";
import type { GetWorkItemResponse, VisibleReference, WorkItem, WorkResult } from "@/api/types.gen";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { OutcomeLegend } from "@/components/practice-vocabulary/OutcomeStrip";
import { Badge } from "@/components/ui/badge";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { CopyButton } from "@/components/ui/copy-button";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/hooks/use-now";
import { ReviewedItem, FindingLink } from "@/integrations/citations/EvidenceFrame";
import { FindingTargets } from "@/integrations/citations/FindingTarget";
import type { ItemParts, ItemLinks } from "@/integrations/define-integration";
import { ItemArrival, type Arrival } from "@/integrations/items/ArrivalTarget";
import { describeRef, emptyScope, placeName } from "@/integrations/items/ladder";
import { usePresentation } from "@/integrations/items/presentation";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { useWorkReference } from "@/integrations/items/work-reference";
import { byProvider, useArtwork } from "@/integrations/registry";
import { timeAgo, formatTime, formatDate } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import type { PanelState } from "@/lib/panel-state";
import { capitalise, hasText } from "@/lib/text";
import { LinkedWork, type WorkLink } from "./LinkedWork";

export type WorkItemState = PanelState<{
	reference: VisibleReference;
	asOf: Date;
	revision?: string;
	links: WorkLink[];
	renderItem?: (parts: ItemParts) => ReactElement;
	renderPart?: (anchor: string, parts: ItemParts) => ReactElement | undefined;
	work?: WorkItem;
	history?: ReactElement;
	feedback?: ReactElement;
	reviews?: ReactElement;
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

interface WorkItemDetailsProps extends ItemLinks {
	at?: Arrival;
	lineResult?: { anchor: string; result: WorkResult; history?: ReactNode; threadId?: string };
	openInFrame?: boolean;
	part?: string;
	state: WorkItemState;
	frame: { back: ReactElement } | "panel";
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

export function WorkItemDetails({
	state,
	frame,
	openInFrame,
	at,
	lineResult,
	part,
	...navigation
}: WorkItemDetailsProps) {
	const now = useNow();
	const item = state.status === "ready" ? state.reference : undefined;
	const Discussion = useArtwork(item?.origin.provider)?.discussion;
	const subject = item && describeRef(item, "named", emptyScope);
	const title = subject?.text ?? "Work";
	const tool = item && byProvider.get(item.origin.provider);
	let description: ReactNode;
	const drawer = frame === "panel";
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
			const { revision, reference, discussion } = state;
			const source =
				subject?.href ??
				discussion?.messages.find((message) => !message.reply && message.ts === discussion.threadTs)
					?.url;
			const level = drawer ? 3 : 2;
			const { review } = state;
			const feedback = (
				<>
					{review && (
						<ItemReview
							review={review}
							level={level}
							reference={reference}
							resultLink={navigation.resultLink}
						/>
					)}
					{state.feedback}
					{state.reviews}
				</>
			);
			const open =
				source === undefined ? undefined : (
					<ProviderLink href={source} explicit>
						Open in {tool?.openIn?.(reference.kind) ?? reference.origin.name}
					</ProviderLink>
				);
			const messages =
				Discussion && discussion && discussion.messages.length > 0 ? (
					<Discussion discussion={discussion} actors={state.discussionActors} />
				) : undefined;
			if (part !== undefined || state.renderItem) {
				return (
					<ItemArrival value={at}>
						<NativeItem
							state={state}
							frame={frame}
							part={part}
							lineResult={lineResult?.anchor === part ? lineResult : undefined}
							parts={{
								...navigation,
								density: drawer ? "level" : "page",
								level,
								reference,
								asOf: state.asOf,
								revision,
								review: feedback,
								open: openInFrame === true ? undefined : open,
								discussion: messages,
								links:
									state.links.length > 0 ? (
										<LinkedWork links={state.links} level={level} />
									) : undefined,
								history: state.history,
							}}
						/>
					</ItemArrival>
				);
			}
			description = (
				<ItemDescription state={state} open={openInFrame === true ? undefined : open} now={now} />
			);
			body = (
				<div className="grid min-w-0 grid-cols-1 gap-6">
					{feedback}
					{messages && (
						<Suspense fallback={null}>
							<Section title="Thread" level={level} data-agent-hidden>
								{messages}
							</Section>
						</Suspense>
					)}
					{state.history && (
						<Section title="History" level={level} data-agent-hidden>
							{state.history}
						</Section>
					)}
					<LinkedWork links={state.links} level={level} />
				</div>
			);
		}
	}
	if (drawer) {
		return (
			<div data-agent-hidden className="flex flex-col gap-6">
				<div className="grid gap-2">
					<h2 className="text-xl font-semibold text-balance wrap-anywhere">{title}</h2>
					{description}
				</div>
				{body}
			</div>
		);
	}
	return (
		<PageLayout data-agent-hidden>
			<PageHeader title={title} description={description} back={frame.back} />
			{body}
		</PageLayout>
	);
}

function NativeItem({
	state,
	frame,
	parts,
	part,
	lineResult,
}: {
	state: Extract<WorkItemState, { status: "ready" }>;
	frame: WorkItemDetailsProps["frame"];
	part?: string;
	parts: ItemParts;
	lineResult?: WorkItemDetailsProps["lineResult"];
}) {
	const result =
		lineResult &&
		state.review?.results?.find(({ resultId }) => resultId === lineResult.result.resultId);
	const content =
		part === undefined
			? state.renderItem?.(parts)
			: state.renderPart?.(part, { ...parts, threadId: result ? lineResult.threadId : undefined });
	const native = (
		<Suspense
			fallback={
				<LoadingRegion label="Loading work…">
					<Skeleton className="h-32 w-full" />
				</LoadingRegion>
			}
		>
			<FindingLink value={parts.partLink}>
				<FindingTargets revision={parts.revision}>
					{content && result ? (
						<div className="@container">
							<div className="grid min-w-0 grid-cols-1 items-start gap-4 @3xl:grid-cols-[minmax(0,2fr)_minmax(16rem,1fr)]">
								<div className="min-w-0">{content}</div>
								<Section
									title={<ReviewTitle />}
									level={parts.level}
									className={reviewSurface}
									size="sm"
								>
									<div className="grid gap-2 text-sm">
										<ResultTitle result={result} resultLink={parts.resultLink} />
										{hasText(result.explanation) && (
											<p className="wrap-anywhere whitespace-pre-wrap">{result.explanation}</p>
										)}
										{lineResult.history != null && (
											<div className="text-xs wrap-anywhere text-muted-foreground">
												{lineResult.history}
											</div>
										)}
									</div>
								</Section>
							</div>
						</div>
					) : (
						(content ?? <p className="text-sm text-muted-foreground">Content unavailable</p>)
					)}
				</FindingTargets>
			</FindingLink>
		</Suspense>
	);
	return frame === "panel" ? (
		<div data-agent-hidden>{native}</div>
	) : (
		<PageLayout data-agent-hidden className="gap-4 @3xl/surface:gap-4">
			<div>{frame.back}</div>
			{native}
		</PageLayout>
	);
}

const reviewSurface = "min-w-0 rounded-lg border bg-card p-4 text-card-foreground";

function ReviewTitle() {
	return (
		<span className="inline-flex items-center gap-2">
			<HephaestusMark />
			Hephaestus review
		</span>
	);
}

function ResultTitle({
	result,
	resultLink,
}: {
	result: WorkResult;
	resultLink?: ItemLinks["resultLink"];
}) {
	const { resultId, practiceName, outcome } = result;
	return (
		<div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1">
			{resultLink ? (
				<InlineLink render={resultLink(resultId)} tone="action">
					{practiceName}
				</InlineLink>
			) : (
				<span className="font-medium wrap-anywhere">{practiceName}</span>
			)}
			<StatusBadge def={definitionFor(OUTCOME_DEFS, outcome)} />
		</div>
	);
}

function ItemReview({
	resultLink,
	review,
	level,
	reference,
}: {
	resultLink?: ItemLinks["resultLink"];
	review: NonNullable<Extract<WorkItemState, { status: "ready" }>["review"]>;
	level: 2 | 3;
	reference: VisibleReference;
}) {
	const now = useNow();
	const results = review.results ?? [];
	const met = results.filter((result) => result.outcome === "MET");
	const open = results.filter((result) => result.outcome !== "MET");
	function rows(items: typeof results, label: string) {
		return (
			<ul aria-label={label} className="divide-y text-sm">
				{items.map((result) => (
					<li
						id={`result-${result.resultId}`}
						key={result.resultId}
						className="grid scroll-mt-4 gap-1 py-3 first:pt-0 last:pb-0"
					>
						<ResultTitle result={result} resultLink={resultLink} />
						{!result.evidence && hasText(result.explanation) && (
							<p className="wrap-anywhere whitespace-pre-wrap">{result.explanation}</p>
						)}
						<ReviewedItem value={reference}>{result.evidence}</ReviewedItem>
					</li>
				))}
			</ul>
		);
	}
	const showCounts =
		(review.results?.length ?? 0) <
		Object.values(review.counts).reduce((sum, total) => sum + total, 0);
	return (
		<Section
			title={<ReviewTitle />}
			className={reviewSurface}
			level={level}
			description={
				<>
					{review.reviewedPerson && <>Review of {review.reviewedPerson.displayName}’s work · </>}
					<time
						title={`${formatDate(review.recordedAt)}, ${formatTime(review.recordedAt)}`}
						dateTime={review.recordedAt.toISOString()}
					>
						{timeAgo(review.recordedAt, now)}
					</time>
				</>
			}
			actions={
				<InlineLink render={review.link} tone="action" size="sm">
					Open review
				</InlineLink>
			}
			data-agent-hidden
		>
			{showCounts && (
				<OutcomeLegend
					label="Observations in this review"
					slots={Object.entries(review.counts).map(([key, total]) => ({
						key,
						count: total,
						def: definitionFor(OUTCOME_DEFS, key),
					}))}
				/>
			)}
			{open.length > 0 && rows(open, "Practice results")}
			{met.length > 0 && (
				<Collapsible>
					<CollapsibleSummary>
						{met.length === 1 ? "1 practice met" : `${met.length} practices met`}
					</CollapsibleSummary>
					<CollapsibleContent>{rows(met, "Practices met")}</CollapsibleContent>
				</Collapsible>
			)}
		</Section>
	);
}

function ItemDescription({
	state,
	open,
	now,
}: {
	state: Extract<WorkItemState, { status: "ready" }>;
	open?: ReactElement;
	now: number;
}) {
	const { reference, revision, work, asOf } = state;
	const commit =
		reference.kind === "scm.pull_request" &&
		revision !== undefined &&
		/^[a-f0-9]{7,64}$/iu.test(revision);
	return (
		<div data-agent-hidden className="grid gap-2">
			<ItemSource item={reference} work={work} />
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
					<time title={`${formatDate(asOf)}, ${formatTime(asOf)}`} dateTime={asOf.toISOString()}>
						{timeAgo(asOf, now)}
					</time>
				</span>
				{open}
			</div>
		</div>
	);
}
