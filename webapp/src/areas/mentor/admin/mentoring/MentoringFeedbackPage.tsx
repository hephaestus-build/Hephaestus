import { MessageSquareIcon } from "lucide-react";
import type { ReactNode } from "react";

import type {
	FeedbackSettings,
	MentoringDeliverySummary,
	PracticeSettings,
	MentoringComment,
} from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { FeedbackSendingStatus } from "@/components/practice-vocabulary/FeedbackSendingStatus";
import { Button } from "@/components/ui/button";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { Skeleton } from "@/components/ui/skeleton";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";

interface MentoringFeedbackPageProps {
	sending: PanelState<{ deliveryStatus: FeedbackSettings["deliveryStatus"] }>;
	defaults: PanelState<{
		settings: Pick<PracticeSettings, "defaultFeedbackMode" | "workCopyEnabled">;
		editDefault: ReactNode;
	}>;
	exceptions?: ReactNode;
	pending: boolean;
	onSetSending: (status: FeedbackSettings["deliveryStatus"]) => void;
	summary: PanelState<{ summary: MentoringDeliverySummary }>;
	comments: PagedListState<MentoringComment>;
	failedOnly: boolean;
	onChooseFailed: (failedOnly: boolean) => void;
	repairFor: (reason: string) => ReactNode;
	rowActions: (row: MentoringComment) => ReactNode;
	rowTitle: (row: MentoringComment) => ReactNode;
	rowStatus: (row: MentoringComment) => ReactNode;
}

export function MentoringFeedbackPage({
	sending,
	defaults,
	exceptions,
	pending,
	onSetSending,
	summary,
	comments,
	failedOnly,
	onChooseFailed,
	repairFor,
	rowActions,
	rowTitle,
	rowStatus,
}: MentoringFeedbackPageProps) {
	const failureCount =
		summary.status === "ready"
			? summary.summary.openFailures.reduce((count, cause) => count + cause.count, 0)
			: undefined;
	const stopped = sending.status === "ready" && sending.deliveryStatus === "PAUSED";
	const stopLabel = pending ? "Stopping…" : "Stop sending feedback";
	const startLabel = pending ? "Starting…" : "Start again";
	return (
		<PageLayout>
			<PageHeader title="Mentoring" />
			<Section
				title="Feedback in this workspace"
				actions={
					sending.status === "ready" ? (
						<Button
							type="button"
							variant={stopped ? "default" : "outline"}
							pending={pending}
							data-agent-confirm="Changes whether Hephaestus sends new feedback in this workspace."
							onClick={() => onSetSending(stopped ? "ACTIVE" : "PAUSED")}
						>
							{stopped ? startLabel : stopLabel}
						</Button>
					) : undefined
				}
			>
				{sending.status === "loading" && <Skeleton className="h-6 w-40" />}
				{sending.status === "error" && (
					<QueryErrorAlert title="We could not load sending settings" {...sending} />
				)}
				{sending.status === "ready" && (
					<p className="text-sm">
						{stopped
							? "Stopped. Reviews continue, and feedback withheld during the pause stays unsent."
							: "On. Each practice decides whether feedback goes out after a review."}
					</p>
				)}
				{defaults.status === "loading" && <Skeleton className="h-6 w-3/4" />}
				{defaults.status === "error" && (
					<QueryErrorAlert title="We could not load the workspace default" {...defaults} />
				)}
				{defaults.status === "ready" && (
					<p className="text-sm text-muted-foreground">
						<FeedbackSendingStatus deliveryStatus="ACTIVE" settings={defaults.settings} />{" "}
						{defaults.editDefault}
					</p>
				)}
				{exceptions}
			</Section>
			<Section title="Delivery" description="Only workspace admins see this.">
				{summary.status === "error" && (
					<QueryErrorAlert title="We could not load delivery counts" {...summary} />
				)}
				{summary.status === "ready" && summary.summary.openFailures.length > 0 && (
					<ItemGroup variant="outline" aria-label="Delivery problems">
						{summary.summary.openFailures.map((cause) => (
							<Item key={cause.reason} variant="row" role="listitem">
								<ItemContent>
									<ItemTitle>{cause.description}</ItemTitle>
									<ItemDescription>{formatNumber(cause.count)} to check</ItemDescription>
								</ItemContent>
								<ItemActions>{repairFor(cause.reason)}</ItemActions>
							</Item>
						))}
					</ItemGroup>
				)}
				<SegmentedControl
					aria-label="Comment delivery filter"
					value={failedOnly ? "FAILED" : "ALL"}
					onValueChange={(next) => {
						if (next !== null) {
							onChooseFailed(next === "FAILED");
						}
					}}
				>
					<SegmentedControlItem value="ALL">All comments</SegmentedControlItem>
					<SegmentedControlItem value="FAILED">
						Failed{failureCount === undefined ? "" : ` (${formatNumber(failureCount)})`}
					</SegmentedControlItem>
				</SegmentedControl>
				{comments.status === "loading" && (
					<div role="region" aria-busy="true" aria-label="Loading comments" className="space-y-2">
						<Skeleton className="h-14 w-full" />
						<Skeleton className="h-14 w-full" />
					</div>
				)}
				{comments.status === "error" && (
					<QueryErrorAlert title="We could not load comments" {...comments} />
				)}
				{comments.status === "ready" && (
					<>
						{comments.refreshFailure && (
							<QueryErrorAlert title="We could not refresh comments" {...comments.refreshFailure} />
						)}
						{comments.rows.length === 0 ? (
							<EmptyState
								headingLevel={3}
								icon={<MessageSquareIcon />}
								title={failedOnly ? "No failed comments" : "No comments yet"}
							/>
						) : (
							<ItemGroup variant="outline" aria-label="Comments on the work">
								{comments.rows.map((row) => (
									<Item key={row.id} variant="row" role="listitem">
										<ItemMedia variant="icon">
											<MessageSquareIcon aria-hidden />
										</ItemMedia>
										<ItemContent>
											<ItemTitle>{rowTitle(row)}</ItemTitle>
											<ItemDescription>
												{row.postedAt === null ? "Recorded " : "Posted "}
												<RelativeTime value={row.postedAt ?? row.attemptedAt} />
											</ItemDescription>
										</ItemContent>
										<ItemActions>
											{rowStatus(row)}
											{rowActions(row)}
										</ItemActions>
									</Item>
								))}
							</ItemGroup>
						)}
						<LoadMore {...comments} items="earlier comments" loadOnPress />
					</>
				)}
				{summary.status === "ready" && (
					<p className="text-sm text-muted-foreground">
						Private feedback in the last seven complete days (UTC).{" "}
						{summary.summary.sent == null ? "Fewer than 5" : formatNumber(summary.summary.sent)}{" "}
						sent,{" "}
						{summary.summary.withheld == null
							? "fewer than 5"
							: formatNumber(summary.summary.withheld)}{" "}
						not sent.
					</p>
				)}
			</Section>
		</PageLayout>
	);
}
