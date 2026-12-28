import { MessageSquareIcon, TriangleAlertIcon } from "lucide-react";
import { type ReactNode, useId, useState } from "react";

import type {
	FeedbackSettings,
	MentoringDeliverySummary,
	PracticeSettings,
	MentoringComment,
	UpdatePracticeSettingsRequest,
} from "@/api/types.gen";
import { PrivateFeedbackActivity } from "./PrivateFeedbackActivity";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { FeedbackSendingStatus } from "@/components/practice-vocabulary/FeedbackSendingStatus";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Field, FieldLabel } from "@/components/ui/field";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";

interface WorkspaceDefaultProps {
	settings: Pick<
		PracticeSettings,
		"defaultFeedbackMode" | "defaultFeedbackModeOverride" | "workCopyEnabled"
	>;
	pending: boolean;
	onChange: (body: UpdatePracticeSettingsRequest) => void;
}

interface MentoringFeedbackPageProps {
	sending: PanelState<{ deliveryStatus: FeedbackSettings["deliveryStatus"] }>;
	defaults: PanelState<WorkspaceDefaultProps>;
	exceptions?: ReactNode;
	workLimits?: ReactNode;
	reviewOnly?: boolean;
	publicDelivery?: boolean;
	privateDelivery?: boolean;
	workCopyAvailable?: boolean;
	commentSource?: string;
	deliveryBreakdown?: ReactNode;
	history?: ReactNode;
	activity?: ReactNode;
	commentFrom?: string;
	commentTo?: string;
	commentReason?: string;
	onClearCommentDates?: () => void;
	onClearCommentReason?: () => void;
	pending: boolean;
	onSetSending: (status: FeedbackSettings["deliveryStatus"]) => void;
	summary: PanelState<{ summary: MentoringDeliverySummary }>;
	connectionFailures?: { id: string; title: string; openedAt: Date; repair: ReactNode }[];
	comments: PagedListState<MentoringComment>;
	deliveryAvailable?: boolean;
	failedOnly: boolean;
	onChooseFailed: (failedOnly: boolean) => void;
	commentsFor?: (reason: string, count: number) => ReactNode;
	repairFor: (reason: string) => ReactNode;
	rowActions: (row: MentoringComment) => ReactNode;
	rowTitle: (row: MentoringComment) => ReactNode;
	rowStatus: (row: MentoringComment) => ReactNode;
}

const NO_CONNECTION_FAILURES: NonNullable<MentoringFeedbackPageProps["connectionFailures"]> = [];

export function MentoringFeedbackPage({
	sending,
	defaults,
	exceptions,
	workLimits,
	reviewOnly = false,
	publicDelivery = true,
	privateDelivery = true,
	workCopyAvailable = publicDelivery,
	commentSource = "this work",
	deliveryBreakdown,
	history,
	activity,
	commentFrom,
	commentTo,
	commentReason,
	onClearCommentDates,
	onClearCommentReason,
	pending,
	onSetSending,
	summary,
	connectionFailures = NO_CONNECTION_FAILURES,
	comments,
	deliveryAvailable = true,
	failedOnly,
	onChooseFailed,
	commentsFor,
	repairFor,
	rowActions,
	rowTitle,
	rowStatus,
}: MentoringFeedbackPageProps) {
	const failureCount =
		summary.status === "ready"
			? summary.summary.openFailures.reduce((count, cause) => count + cause.count, 0)
			: undefined;
	return (
		<PageLayout>
			<PageHeader title="Mentoring" />
			{publicDelivery || privateDelivery ? (
				<WorkspaceSending
					sending={sending}
					defaults={defaults}
					pending={pending}
					onSetSending={onSetSending}
					publicDelivery={workCopyAvailable}
					exceptions={exceptions}
					workLimits={workLimits}
				/>
			) : (
				<Section title="Feedback in this workspace">
					{reviewOnly ? (
						<p className="text-sm">
							Document reviews send no feedback to authors. Admins can read the results in Reviews
							and choose which practices run on documents in Practices.
						</p>
					) : (
						workLimits
					)}
				</Section>
			)}
			{deliveryAvailable && (publicDelivery || connectionFailures.length > 0) && (
				<OpenDeliveryFailures
					summary={summary}
					commentsFor={commentsFor}
					repairFor={repairFor}
					connectionFailures={connectionFailures}
				/>
			)}
			{deliveryAvailable && activity}
			{deliveryAvailable && deliveryBreakdown}
			{deliveryAvailable && privateDelivery && summary.status === "ready" && (
				<PrivateFeedbackActivity current={summary.summary.current} />
			)}
			{publicDelivery && (
				<Section
					title="Comments on the work"
					id="comments-on-the-work"
					actions={
						deliveryAvailable && Boolean(history) ? (
							<Button variant="outline" size="sm" render={<a href="#feedback-history" />}>
								Feedback history and filters
							</Button>
						) : undefined
					}
					description={
						deliveryAvailable
							? undefined
							: "Workspace admins who belong to this workspace can see delivery."
					}
				>
					{deliveryAvailable && (
						<>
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
									To check{failureCount === undefined ? "" : ` (${formatNumber(failureCount)})`}
								</SegmentedControlItem>
							</SegmentedControl>
							{comments.status === "loading" && (
								<div
									role="region"
									aria-busy="true"
									aria-label="Loading comments"
									className="space-y-2"
								>
									<Skeleton className="h-14 w-full" />
									<Skeleton className="h-14 w-full" />
								</div>
							)}
							{comments.status === "error" && (
								<QueryErrorAlert title="We could not load comments" {...comments} />
							)}
							{commentFrom !== undefined && (
								<p className="flex flex-wrap items-center gap-2 text-sm">
									Posted {commentFrom}
									{commentTo === commentFrom ? "" : ` to ${commentTo ?? "today"}`} (UTC)
									<Button type="button" variant="ghost" size="sm" onClick={onClearCommentDates}>
										Clear date
									</Button>
								</p>
							)}
							{commentReason !== undefined && (
								<p className="flex flex-wrap items-center gap-2 text-sm">
									{commentReason}
									<Button type="button" variant="ghost" size="sm" onClick={onClearCommentReason}>
										Clear reason
									</Button>
								</p>
							)}
							{comments.status === "ready" && (
								<>
									{comments.refreshFailure && (
										<QueryErrorAlert
											title="We could not refresh comments"
											{...comments.refreshFailure}
										/>
									)}
									{comments.rows.length === 0 ? (
										<EmptyState
											headingLevel={3}
											icon={<MessageSquareIcon />}
											title={
												failedOnly
													? `No comments to check on ${commentSource}`
													: `No comments on ${commentSource} yet`
											}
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
															Tried <RelativeTime value={row.attemptedAt} />
															{row.postedAt != null && (
																<>
																	{" "}
																	· Posted <RelativeTime value={row.postedAt} />
																</>
															)}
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
						</>
					)}
				</Section>
			)}
			{deliveryAvailable && history}
		</PageLayout>
	);
}

function WorkspaceSending({
	sending,
	defaults,
	pending,
	onSetSending,
	publicDelivery = true,
	exceptions,
	workLimits,
}: Pick<
	MentoringFeedbackPageProps,
	| "sending"
	| "defaults"
	| "pending"
	| "onSetSending"
	| "publicDelivery"
	| "exceptions"
	| "workLimits"
>) {
	const stopped = sending.status === "ready" && sending.deliveryStatus === "PAUSED";
	const stopLabel = pending ? "Stopping…" : "Stop sending feedback";
	const startLabel = pending ? "Starting…" : "Start again";
	return (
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
				<WorkspaceDefault {...defaults} showWorkCopy={publicDelivery} />
			)}
			{workLimits}
			{exceptions}
		</Section>
	);
}

function OpenDeliveryFailures({
	summary,
	commentsFor,
	repairFor,
	connectionFailures = NO_CONNECTION_FAILURES,
}: Pick<
	MentoringFeedbackPageProps,
	"summary" | "commentsFor" | "repairFor" | "connectionFailures"
>) {
	const failures = summary.status === "ready" ? summary.summary.openFailures : [];
	const hasFailures = failures.length > 0 || connectionFailures.length > 0;
	if (!hasFailures && summary.status !== "error") {
		return null;
	}
	return (
		<Section title="Delivery problems" id="open-delivery-failures">
			{summary.status === "error" && (
				<QueryErrorAlert title="We could not load delivery counts" {...summary} />
			)}
			{hasFailures && (
				<ItemGroup variant="outline" aria-label="Delivery problems">
					{failures.map((cause) => (
						<Item key={cause.reason} variant="row" role="listitem">
							<ItemContent>
								<ItemTitle>{cause.description}</ItemTitle>
								<ItemDescription>
									{commentsFor?.(cause.reason, cause.count) ??
										`${formatNumber(cause.count)} to check`}
									{" · Oldest "}
									<RelativeTime value={cause.oldestFailure} />
								</ItemDescription>
							</ItemContent>
							<ItemActions>{repairFor(cause.reason)}</ItemActions>
						</Item>
					))}
					{connectionFailures.map(({ id, title, openedAt, repair }) => (
						<Item key={id} id={id} variant="row" role="listitem" className="scroll-mt-24">
							<ItemMedia variant="icon">
								<TriangleAlertIcon aria-hidden />
							</ItemMedia>
							<ItemContent>
								<ItemTitle>{title}</ItemTitle>
								<ItemDescription>
									First seen <RelativeTime value={openedAt} />
								</ItemDescription>
							</ItemContent>
							<ItemActions>{repair}</ItemActions>
						</Item>
					))}
				</ItemGroup>
			)}
		</Section>
	);
}

function WorkspaceDefault({
	settings,
	pending,
	onChange,
	showWorkCopy,
}: WorkspaceDefaultProps & { showWorkCopy: boolean }) {
	const [confirmAutomatic, setConfirmAutomatic] = useState(false);
	const id = useId();
	const currentMode = settings.defaultFeedbackMode;
	const copyLocked = currentMode === "OFF";
	return (
		<Collapsible>
			<p className="text-sm text-muted-foreground">
				{currentMode === "ON_REQUEST" ? (
					"Practices that follow the workspace keep the saved Only when asked mode."
				) : (
					<FeedbackSendingStatus
						deliveryStatus="ACTIVE"
						settings={{ ...settings, workCopyEnabled: showWorkCopy && settings.workCopyEnabled }}
					/>
				)}
			</p>
			<CollapsibleSummary>Change the workspace default</CollapsibleSummary>
			<CollapsibleContent>
				<div className="grid gap-3 rounded-lg border p-4">
					<p className="text-sm text-muted-foreground">
						This applies to practices that follow the workspace.
					</p>
					{currentMode === "ON_REQUEST" && (
						<p className="text-sm">Choose Automatic or Off to change the saved setting.</p>
					)}
					<RadioGroup<"AUTOMATIC" | "OFF">
						aria-label="Workspace feedback mode"
						className="flex flex-wrap gap-4"
						value={currentMode === "ON_REQUEST" ? null : currentMode}
						disabled={pending}
						onValueChange={(mode, details) => {
							details.cancel();
							if (mode === "AUTOMATIC") {
								setConfirmAutomatic(true);
							} else {
								onChange({ defaultFeedbackMode: mode });
							}
						}}
					>
						<Field orientation="horizontal">
							<RadioGroupItem value="AUTOMATIC" id={`${id}-automatic`} />
							<FieldLabel htmlFor={`${id}-automatic`}>Automatic</FieldLabel>
						</Field>
						<Field orientation="horizontal">
							<RadioGroupItem value="OFF" id={`${id}-off`} />
							<FieldLabel htmlFor={`${id}-off`}>Off</FieldLabel>
						</Field>
					</RadioGroup>
					{showWorkCopy && (
						<Field orientation="horizontal">
							<Switch
								id={`${id}-work-copy`}
								size="sm"
								checked={settings.workCopyEnabled && !copyLocked}
								disabled={copyLocked}
								pending={pending}
								aria-describedby={copyLocked ? `${id}-copy-note` : undefined}
								data-agent-confirm="Changes whether practices that follow the workspace can post a copy of feedback on the work."
								onCheckedChange={(workCopyEnabled, details) => {
									details.cancel();
									onChange({ workCopyEnabled });
								}}
							/>
							<FieldLabel htmlFor={`${id}-work-copy`}>Post on the work</FieldLabel>
						</Field>
					)}
					{copyLocked && (
						<p id={`${id}-copy-note`} className="text-sm text-muted-foreground">
							Feedback is off for practices that follow the workspace.
						</p>
					)}
					{settings.defaultFeedbackModeOverride !== null && (
						<Button
							type="button"
							variant="ghost"
							size="sm"
							className="w-fit"
							disabled={pending}
							data-agent-confirm="Resets the workspace default to Automatic with Post on the work off."
							onClick={() => onChange({ reset: ["DEFAULT_FEEDBACK_MODE"] })}
						>
							Reset to Automatic without a copy
						</Button>
					)}
				</div>
			</CollapsibleContent>
			<ConfirmDialog
				subject={confirmAutomatic ? "AUTOMATIC" : null}
				title={() => "Send feedback automatically?"}
				description="New feedback that passes all checks can reach practice pages and conversations. Where allowed, Post on the work adds a copy on the work."
				confirmLabel="Send automatically"
				confirmVariant="default"
				onConfirm={() => onChange({ defaultFeedbackMode: "AUTOMATIC" })}
				onClose={() => setConfirmAutomatic(false)}
			/>
		</Collapsible>
	);
}
