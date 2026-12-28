import { Link } from "@tanstack/react-router";
import { CircleHelp, ClipboardCheck, PauseCircle, TriangleAlert } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import type { WorkspaceOverview } from "@/api/types.gen";
import { rangeScope, scopeSearch } from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import { reviewRangeStart } from "@/areas/reviews/admin/practice-reviews/review-range";
import type { FeedbackSearch } from "@/areas/reviews/admin/practice-reviews/review-search";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { pageIcons } from "@/components/patterns/navigation/page-icons";
import {
	OverviewAttention,
	OverviewDecisions,
	OverviewStatus,
} from "@/components/patterns/page/AdminOverview";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { workspaceAdminEntries } from "@/lib/commands/admin-pages";
import { memberEntries } from "@/lib/commands/member-pages";
import { entryLabel, PAGE_LABELS, type PageId } from "@/lib/navigation-labels";
import { connectionNoticeTitle } from "@/lib/provider/connection-notice-title";
import { DETAIL_ROUTE } from "@/lib/provider/integration-routes";
import { getProviderLabel } from "@/lib/provider/provider-labels";

export type WorkspaceOverviewState =
	| { status: "loading" }
	| { status: "error"; error: unknown }
	| { status: "ready"; overview: WorkspaceOverview; refreshFailed?: boolean };

interface WorkspaceOverviewPageProps {
	workspaceSlug: string;
	state: WorkspaceOverviewState;
	onRetry: () => void;
	retrying?: boolean;
	member?: boolean;
	reviewActivity?: ReactNode;
	setupDetails?: ReactNode;
	integrationStatus?: ReactNode;
	budgetStatus?: ReactNode;
	additionalUnchecked?: readonly string[];
	checkingDetails?: boolean;
	integrationNeedsAttention?: boolean;
	feedbackSupported?: boolean;
	setupComplete?: boolean;
}

interface Fault {
	delivery?: "FAILED" | "UNCONFIRMED";
	title: string;
	page: PageId;
}

const overviewStatuses = {
	problem: {
		label: "Needs attention",
		icon: TriangleAlert,
		badgeVariant: "destructive",
		description: "An action failed.",
	},
	stopped: {
		label: "Stopped",
		icon: PauseCircle,
		badgeVariant: "secondary",
		description: "This action is stopped.",
	},
	unknown: {
		label: "Unchecked",
		icon: CircleHelp,
		badgeVariant: "warning",
		description: "Hephaestus could not check this.",
	},
	setup: {
		label: "Setup needed",
		icon: CircleHelp,
		badgeVariant: "secondary",
		description: "An admin needs to choose a setting.",
	},
} satisfies StatusDefs<"problem" | "stopped" | "unknown" | "setup">;

const reviewFaults = {
	QUEUE_STALLED: {
		title: "Reviews are waiting and none finished in the last hour",
		page: "all-reviews",
	},
	QUEUE_HELD_FOR_BUDGET: {
		title: "Reviews are waiting for an AI budget",
		page: "workspace-ai-usage",
	},
	NO_MODEL: { title: "A practice needs a review model", page: "workspace-ai-models" },
	UNOFFERED_CAPABILITIES: {
		title: "A model lacks tools that a practice needs",
		page: "workspace-ai-models",
	},
	UNCAPTURABLE_READS: {
		title: "A practice cannot read the evidence it needs",
		page: "practice-setup",
	},
	NOTHING_IN_SCOPE: {
		title: "The review scope excludes all available work or people",
		page: "review-settings",
	},
} satisfies Partial<Record<NonNullable<WorkspaceOverview["reviews"]>["faults"][number], Fault>>;

const repairLabels = {
	"all-reviews": "Open review queue",
	"review-settings": "Open review settings",
	"workspace-ai-models": "Open models",
	"workspace-ai-usage": "Open usage",
	"sent-feedback": "Open delivery failures",
} satisfies Partial<Record<PageId, string>>;

function feedbackStatus(
	feedback: NonNullable<WorkspaceOverview["feedback"]>,
	silentMode: WorkspaceOverview["silentMode"],
) {
	if (feedback.paused === true) {
		return "Sending outside Hephaestus is stopped";
	}
	if (silentMode === true) {
		return "Server silent mode holds back feedback outside Hephaestus";
	}
	if (feedback.automatic === true) {
		if (feedback.workCopyEnabled === undefined) {
			return "Automatic";
		}
		return feedback.workCopyEnabled
			? "Automatic, with a copy on the work"
			: "Automatic · no copies on the work";
	}
	if (feedback.onRequest === true) {
		return "On request";
	}
	return feedback.automatic === false && feedback.onRequest === false
		? "Feedback is stopped"
		: undefined;
}

function modelStatus(models: NonNullable<WorkspaceOverview["models"]>) {
	if (models.budgetReached === true) {
		return "Budget reached";
	}
	if (models.unpricedUsage === true) {
		return "Unpriced calls block the AI budget";
	}
	if (models.reviewNeedsBudget === true) {
		return "Choose a budget";
	}
	if (models.reviewUnavailable === true) {
		return "An assigned review model is unavailable";
	}
	if (models.reviewModel !== undefined) {
		return models.reviewModel;
	}
	if (models.reviewReady !== undefined) {
		return models.reviewReady ? "A review model is ready" : "No review model is ready";
	}
	return null;
}

function chatStatus(models: NonNullable<WorkspaceOverview["models"]>) {
	if (models.chatUnavailable === true) {
		return "An assigned chat model is unavailable";
	}
	if (models.chatReady !== undefined) {
		return models.chatReady ? "A model is ready" : "No model is ready";
	}
	return null;
}

function reviewStatus(reviews: NonNullable<WorkspaceOverview["reviews"]>) {
	if (reviews.automatic === true) {
		return reviews.onRequest === true ? "Automatic and on request" : "Automatic";
	}
	if (reviews.onRequest === true) {
		return "On request";
	}
	return reviews.automatic === false && reviews.onRequest === false ? "Off" : undefined;
}

function rowIssue(failed: boolean, inactive?: "stopped" | "setup") {
	return failed ? "problem" : inactive;
}

function integrationQuickStatus(integrations: WorkspaceOverview["integrations"]) {
	if (integrations === undefined) {
		return;
	}
	const refused = new Set(integrations.faults.map(({ tool }) => tool));
	return [
		...integrations.connected
			.filter((tool) => !refused.has(tool))
			.map((tool) => `${getProviderLabel(tool)} connected`),
		...integrations.faults.map(connectionNoticeTitle),
	].join(" · ");
}

function overviewRows(
	{ reviews, feedback, models, integrations, silentMode }: WorkspaceOverview,
	member: boolean,
) {
	const reviewsOff = reviews?.automatic === false && reviews.onRequest === false;
	const feedbackOff =
		feedback?.paused === true || (feedback?.automatic === false && feedback.onRequest === false);
	const connectionStatus = integrationQuickStatus(integrations);
	return [
		{
			label: "Reviews",
			page: reviewsOff ? "review-settings" : "all-reviews",
			icon: pageIcons["practice-reviews"],
			issue: rowIssue((reviews?.faults.length ?? 0) > 0, reviewsOff ? "stopped" : undefined),
			value: reviews && reviewStatus(reviews),
		},
		{
			label: "Feedback",
			page: feedbackOff ? "review-settings" : "sent-feedback",
			icon: pageIcons["sent-feedback"],
			issue: feedbackOff || silentMode === true ? "stopped" : undefined,
			value: feedback && feedbackStatus(feedback, silentMode),
		},
		{
			label: "Chat",
			page:
				member && models?.chatReady === true && models.chatUnavailable !== true
					? "ask-hephaestus"
					: "workspace-ai-models",
			icon: pageIcons["ask-hephaestus"],
			issue: rowIssue(
				models?.chatUnavailable === true,
				models?.chatReady === false ? "setup" : undefined,
			),
			value: models && chatStatus(models),
		},
		{
			label: PAGE_LABELS.integrations,
			page: "integrations",
			icon: pageIcons.integrations,
			issue: rowIssue(
				(integrations?.faults.length ?? 0) > 0,
				integrations?.connected.length === 0 ? "setup" : undefined,
			),
			value: connectionStatus === "" ? "None connected" : connectionStatus,
		},
		{
			label: PAGE_LABELS["workspace-ai-models"],
			page: "workspace-ai-models",
			icon: pageIcons["workspace-ai-models"],
			issue: rowIssue(
				models?.budgetReached === true ||
					models?.unpricedUsage === true ||
					models?.reviewUnavailable === true,
				models?.reviewNeedsBudget === true || models?.reviewReady === false ? "setup" : undefined,
			),
			value: models && modelStatus(models),
		},
	] as const;
}

function uncheckedParts(
	overview: WorkspaceOverview,
	rows: readonly ReturnType<typeof overviewRows>[number][],
) {
	const unchecked: string[] = rows.filter(({ value }) => value == null).map(({ label }) => label);
	if (overview.commentDelivery?.failed == null || overview.commentDelivery.unconfirmed == null) {
		unchecked.push("comment delivery");
	}
	if (overview.silentMode == null) {
		unchecked.push("server silent mode");
	}
	if (overview.feedback?.paused === true && overview.feedback.pause == null) {
		unchecked.push("when feedback was stopped");
	}
	if (overview.practicesChosen == null || overview.firstReviewAvailable == null) {
		unchecked.push("setup");
	}
	if (overview.practiceUpdates?.total == null) {
		unchecked.push("catalog updates");
	}
	return unchecked;
}

function workspaceFaults({ reviews, models, commentDelivery }: WorkspaceOverview): Fault[] {
	const budgetReached = models?.budgetReached === true;
	const budgetBlocked = budgetReached || models?.unpricedUsage === true;
	const faults = (reviews?.faults ?? [])
		.filter((code) => code !== "QUEUE_HELD_FOR_BUDGET" || !budgetBlocked)
		.map((code) =>
			definitionFor<Fault, Fault>(reviewFaults, code, {
				title: "A review needs attention",
				page: "all-reviews",
			}),
		);
	if (budgetBlocked) {
		faults.push({
			title: budgetReached ? "The AI budget is used up" : "Unpriced calls block the AI budget",
			page: "workspace-ai-usage",
		});
	}
	const reviewUnavailable = models?.reviewUnavailable === true;
	const chatUnavailable = models?.chatUnavailable === true;
	if (reviewUnavailable && chatUnavailable) {
		faults.push({
			title: "Assigned review and chat models are unavailable",
			page: "workspace-ai-models",
		});
	} else if (chatUnavailable) {
		faults.push({ title: "An assigned chat model is unavailable", page: "workspace-ai-models" });
	} else if (reviewUnavailable && reviews?.faults.includes("NO_MODEL") !== true) {
		faults.push({ title: "An assigned review model is unavailable", page: "workspace-ai-models" });
	}
	if (commentDelivery?.failed === true) {
		faults.push({
			title: "Hephaestus could not post feedback on the work",
			page: "sent-feedback",
			delivery: "FAILED",
		});
	}
	if (commentDelivery?.unconfirmed === true) {
		faults.push({
			title: "Hephaestus could not confirm that feedback reached the work",
			page: "sent-feedback",
			delivery: "UNCONFIRMED",
		});
	}
	return faults;
}

function repairConnection(
	fault: NonNullable<WorkspaceOverview["integrations"]>["faults"][number],
	workspaceSlug: string,
	integrations: ReactElement,
) {
	const destination = definitionFor(DETAIL_ROUTE, fault.tool, undefined);
	const slackRefused = fault.tool === "SLACK" && fault.cause === "CREDENTIAL_REFUSED";
	return {
		id: `${fault.tool}-${fault.cause}`,
		warning: fault.cause === "CREDENTIAL_EXPIRING",
		title: slackRefused ? "Slack refuses the connection" : connectionNoticeTitle(fault),
		detail: (
			<>
				{slackRefused ? "Refused" : "First seen"} <RelativeTime value={fault.openedAt} />.
				{slackRefused && " Feedback and replies cannot reach Slack."}
			</>
		),
		action: (
			<Button
				variant="outline"
				size="sm"
				render={
					destination === undefined ? (
						integrations
					) : (
						<Link to={destination} params={{ workspaceSlug }} />
					)
				}
			>
				{destination && fault.action === "RECONNECT" ? "Reconnect" : "Open"}{" "}
				{getProviderLabel(fault.tool)}
			</Button>
		),
	};
}

function repairFault(
	{ title, page, delivery }: Fault,
	checkedAt: Date,
	link: (page: PageId, search?: Partial<FeedbackSearch>) => ReactElement,
) {
	const label = definitionFor(repairLabels, page, `Open ${entryLabel(page)}`);
	if (delivery === undefined) {
		return {
			id: title,
			title,
			action: (
				<Button variant="outline" size="sm" render={link(page)}>
					{label}
				</Button>
			),
		};
	}
	const now = checkedAt.getTime();
	const search = {
		...scopeSearch(rangeScope(reviewRangeStart(now, "30d"), now)),
		destination: ["ON_WORK" as const],
		state: [delivery],
	};
	return {
		id: title,
		title,
		detail: "Feedback written in the last 30 days.",
		action: (
			<Button variant="outline" size="sm" render={link(page, search)}>
				{delivery === "UNCONFIRMED" ? "Open unconfirmed deliveries" : label}
			</Button>
		),
	};
}

function stoppedFeedback(overview: WorkspaceOverview | undefined, feedbackSupported: boolean) {
	if (overview === undefined) {
		return null;
	}
	if (overview.silentMode === true) {
		return "Server silent mode stops feedback outside Hephaestus.";
	}
	if (overview.feedback?.paused === true) {
		return "Feedback outside Hephaestus is stopped.";
	}
	if (
		feedbackSupported &&
		overview.feedback?.automatic === false &&
		overview.feedback.onRequest === false
	) {
		return "Feedback is stopped.";
	}
	return null;
}

function WorkspaceStatusNote({
	feedback,
	reviewsOff,
	integrationAttention,
	silentMode,
	settings,
}: {
	feedback?: string | null;
	reviewsOff: boolean;
	integrationAttention: boolean;
	silentMode?: boolean;
	settings: ReactElement;
}) {
	return (
		<>
			{integrationAttention && (
				<InlineLink tone="prose" href="#workspace-integrations">
					Check integration status
				</InlineLink>
			)}
			{feedback != null && (
				<span className="block">
					<span>{feedback}</span>{" "}
					{silentMode === true ? (
						"Ask a server admin to turn off silent mode."
					) : (
						<InlineLink tone="prose" render={settings}>
							Open review settings
						</InlineLink>
					)}
				</span>
			)}
			{reviewsOff && (
				<span className="block">
					Reviews are off.{" "}
					<InlineLink tone="prose" render={settings}>
						Open review settings
					</InlineLink>
				</span>
			)}
		</>
	);
}

export function WorkspaceOverviewPage({
	workspaceSlug,
	state,
	onRetry,
	retrying = false,
	member = true,
	reviewActivity,
	setupDetails,
	integrationStatus,
	budgetStatus,
	additionalUnchecked,
	checkingDetails = false,
	integrationNeedsAttention = false,
	feedbackSupported = true,
	setupComplete = false,
}: WorkspaceOverviewPageProps) {
	const entries = [
		...workspaceAdminEntries({ workspaceSlug, isOwner: false }),
		...memberEntries({
			workspaceSlug,
			practicesEnabled: true,
			showConversation: member,
			isAdmin: true,
		}),
	];
	const links = new Map(entries.flatMap(({ pages }) => pages.map(({ id, link }) => [id, link])));
	const link = (page: PageId, search?: Partial<FeedbackSearch>) => (
		<Link {...links.get(page)} search={search} />
	);
	const overview = state.status === "ready" ? state.overview : undefined;
	const rows = overview
		? overviewRows(overview, member).filter(
				({ label }) => feedbackSupported || label !== "Feedback",
			)
		: [];
	const unchecked = overview
		? [...uncheckedParts(overview, rows), ...(additionalUnchecked ?? [])]
		: [];
	const feedbackStopped = stoppedFeedback(overview, feedbackSupported);
	const pause = overview?.feedback?.pause;

	const updates = overview?.practiceUpdates;
	const updateCount = updates?.total ?? 0;
	const setupOpen =
		setupDetails === undefined ? overview?.firstReviewAvailable === false : !setupComplete;
	const reviewsStopped =
		overview?.reviews?.automatic === false && overview.reviews.onRequest === false;
	const connectionFaults = overview?.integrations?.faults ?? [];
	const refreshFailed = state.status === "ready" && state.refreshFailed === true;
	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS["workspace-overview"]} />
			{setupOpen ? setupDetails : null}
			{state.status === "loading" && (
				<div role="region" aria-label="Workspace overview" aria-busy="true" className="space-y-5">
					<Skeleton className="h-20 w-full" aria-hidden />
					<Skeleton className="h-64 w-full" aria-hidden />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load the workspace overview"
					error={state.error}
					pending={retrying}
					onRetry={onRetry}
				/>
			)}
			{overview && (
				<>
					<OverviewAttention
						checkedAt={overview.checkedAt}
						unchecked={unchecked}
						retrying={retrying}
						refreshFailed={refreshFailed}
						onRetry={onRetry}
						allClear={
							!setupOpen &&
							!reviewsStopped &&
							feedbackStopped == null &&
							!checkingDetails &&
							!integrationNeedsAttention
						}
						statusNote={
							<WorkspaceStatusNote
								feedback={feedbackStopped}
								reviewsOff={reviewsStopped}
								integrationAttention={integrationNeedsAttention && connectionFaults.length === 0}
								silentMode={overview.silentMode}
								settings={link("review-settings")}
							/>
						}
						faults={[
							...connectionFaults.map((fault) =>
								repairConnection(fault, workspaceSlug, link("integrations")),
							),
							...workspaceFaults(overview).map((fault) =>
								repairFault(fault, overview.checkedAt, link),
							),
						]}
					/>
					{updateCount > 0 && (
						<OverviewDecisions>
							<ItemGroup variant="outline" render={<ul />}>
								<Item variant="row" render={<li />}>
									<ItemMedia className="text-muted-foreground">
										<ClipboardCheck aria-hidden />
									</ItemMedia>
									<ItemContent>
										<ItemTitle>
											{updateCount === 1 ? (
												<>
													Update of <em>{updates?.name ?? "a practice"}</em>
												</>
											) : (
												`${updateCount} catalog updates`
											)}
										</ItemTitle>
									</ItemContent>
									<ItemActions>
										<Button variant="outline" size="sm" render={link("practice-updates")}>
											{updateCount === 1 ? "Review update" : "Review updates"}
										</Button>
									</ItemActions>
								</Item>
							</ItemGroup>
						</OverviewDecisions>
					)}
					{reviewActivity}
					{integrationStatus}
					<InlineLink
						tone="prose"
						render={<Link {...links.get("workspace-settings")} hash="connection-notices" />}
					>
						See connection notices
					</InlineLink>
					{budgetStatus}
					<OverviewStatus
						rows={rows
							.filter(
								({ label }) =>
									integrationStatus === undefined || label !== PAGE_LABELS.integrations,
							)
							.map(({ label, page, value, icon, issue }) => ({
								id: label,
								label,
								icon,
								link: link(page),
								status:
									value == null || issue ? (
										<StatusBadge
											def={overviewStatuses[value == null ? "unknown" : (issue ?? "unknown")]}
											wrap
										/>
									) : undefined,
								value: (
									<>
										{value ?? "Could not check"}
										{label === "Feedback" && pause && (
											<>
												{" "}
												· {pause.by != null && <>by {pause.by} </>}
												<RelativeTime value={pause.at} tooltip={false} />
											</>
										)}
									</>
								),
							}))}
					/>
					{setupOpen ? null : setupDetails}
				</>
			)}
		</PageLayout>
	);
}
