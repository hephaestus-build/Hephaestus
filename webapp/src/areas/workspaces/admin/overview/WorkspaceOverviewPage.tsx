import { Link } from "@tanstack/react-router";
import { CircleHelp, ClipboardCheck, PauseCircle, TriangleAlert } from "lucide-react";
import type { ReactNode } from "react";

import type { WorkspaceOverview } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { pageIcons } from "@/components/patterns/navigation/page-icons";
import {
	OverviewAttention,
	OverviewDecisions,
	OverviewSetup,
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
import { toUtcDayParam } from "@/lib/date-range-search";
import { formatCapUsd } from "@/lib/money";
import { entryLabel, PAGE_LABELS, type PageId } from "@/lib/navigation-labels";
import { connectionNoticeTitle } from "@/lib/provider/connection-notice-title";
import { DETAIL_ROUTE } from "@/lib/provider/integration-routes";
import { getProviderLabel } from "@/lib/provider/provider-labels";

import { overviewSetupSteps } from "./overview-setup";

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
	setupHidden?: boolean;
	onHideSetup?: () => void;
	setupSummary?: ReactNode;
}

interface Fault {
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
		return feedback.workCopyEnabled === true
			? "Automatic, with a copy on the work"
			: "Automatic · no copies on the work";
	}
	return feedback.onRequest === true ? "On request" : "Feedback is stopped";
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
	return (
		models.reviewModel ??
		(models.reviewReady === true ? "A review model is ready" : "No review model is ready")
	);
}

function chatStatus(models: NonNullable<WorkspaceOverview["models"]>) {
	if (models.chatUnavailable === true) {
		return "An assigned chat model is unavailable";
	}
	return models.chatReady === true ? "A model is ready" : "No model is ready";
}

function reviewStatus(reviews: NonNullable<WorkspaceOverview["reviews"]>) {
	if (reviews.automatic === true) {
		return reviews.onRequest === true ? "Automatic and on request" : "Automatic";
	}
	return reviews.onRequest === true ? "On request" : "Off";
}

function rowIssue(failed: boolean, inactive?: "stopped" | "setup") {
	return failed ? "problem" : inactive;
}

function overviewRows(
	{ reviews, feedback, models, integrations, silentMode }: WorkspaceOverview,
	member: boolean,
) {
	const refused = new Map(integrations?.faults.map((fault) => [fault.tool, fault]));
	const connectionStatus =
		integrations &&
		[
			...integrations.connected
				.filter((tool) => !refused.has(tool))
				.map((tool) => `${getProviderLabel(tool)} works`),
			...integrations.faults.map(connectionNoticeTitle),
		].join(" · ");
	return [
		{
			label: "Reviews",
			page: "all-reviews",
			icon: pageIcons["practice-reviews"],
			issue: rowIssue(
				(reviews?.faults.length ?? 0) > 0,
				reviews?.automatic === false && reviews.onRequest === false ? "stopped" : undefined,
			),
			value: reviews && reviewStatus(reviews),
		},
		{
			label: "Feedback",
			page: member ? "sent-feedback" : "review-settings",
			icon: pageIcons["sent-feedback"],
			issue:
				feedback?.paused === true ||
				silentMode === true ||
				(feedback?.automatic === false && feedback.onRequest === false)
					? "stopped"
					: undefined,
			value: feedback && feedbackStatus(feedback, silentMode),
		},
		{
			label: "Chat",
			page: member ? "ask-hephaestus" : "workspace-ai-models",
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
	if (overview.commentDeliveryFailed == null) {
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
		unchecked.push("practice updates");
	}
	if (overview.reviews != null && overview.reviewActivity?.total == null) {
		unchecked.push("recent review activity");
	}
	if (overview.feedback != null && overview.feedbackSent == null) {
		unchecked.push("recent feedback sent");
	}
	return unchecked;
}

function workspaceFaults(
	{ reviews, models, commentDeliveryFailed }: WorkspaceOverview,
	member: boolean,
): Fault[] {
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
	if (commentDeliveryFailed === true) {
		faults.push({
			title: "Hephaestus could not post feedback on the work",
			page: member ? "sent-feedback" : "integrations",
		});
	}
	return faults;
}

function stoppedFeedback(overview: WorkspaceOverview) {
	if (overview.silentMode === true) {
		return "Server silent mode stops feedback outside Hephaestus.";
	}
	if (overview.feedback?.paused === true) {
		return "Feedback outside Hephaestus is stopped.";
	}
	if (overview.feedback?.automatic === false && overview.feedback.onRequest === false) {
		return "Feedback is stopped.";
	}
	return null;
}

export function WorkspaceOverviewPage({
	workspaceSlug,
	state,
	onRetry,
	retrying = false,
	member = true,
	setupHidden,
	onHideSetup,
	setupSummary,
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
	const link = (page: PageId) => <Link {...links.get(page)} />;
	const overview = state.status === "ready" ? state.overview : undefined;
	const rows = overview ? overviewRows(overview, member) : [];
	const unchecked = overview ? uncheckedParts(overview, rows) : [];
	const feedbackStopped = overview && stoppedFeedback(overview);
	const pause = overview?.feedback?.pause;
	const activity = overview?.reviewActivity;
	const budget = overview?.models?.budget;
	const recentStart = overview && new Date(overview.checkedAt);
	if (recentStart) {
		recentStart.setUTCDate(recentStart.getUTCDate() - 29);
	}
	const updates = overview?.practiceUpdates;
	const updateCount = updates?.total ?? 0;
	const steps = overviewSetupSteps(overview).filter(({ page }) => member || page !== "my-reviews");
	const connectionFaults = overview?.integrations?.faults ?? [];
	const otherFaults = overview ? workspaceFaults(overview, member) : [];
	const refreshFailed = state.status === "ready" && state.refreshFailed === true;
	return (
		<PageLayout width="focused">
			<PageHeader title={PAGE_LABELS["workspace-overview"]} />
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
					{setupHidden !== true && (
						<OverviewSetup
							onHide={onHideSetup}
							steps={steps.map(({ page, label, done }) => ({
								id: page,
								label: <InlineLink render={link(page)}>{label}</InlineLink>,
								done,
								action: page === "review-settings" && done === true && (
									<InlineLink
										tone="muted"
										render={<Link {...links.get(page)} search={{ section: "past-work" }} />}
										className="ms-auto"
									>
										Review recent work
									</InlineLink>
								),
							}))}
						/>
					)}
					<OverviewAttention
						checkedAt={overview.checkedAt}
						unchecked={unchecked}
						retrying={retrying}
						refreshFailed={refreshFailed}
						onRetry={onRetry}
						statusNote={feedbackStopped}
						faults={[
							...connectionFaults.map((fault) => {
								const destination = definitionFor(DETAIL_ROUTE, fault.tool, undefined);
								const slackRefused = fault.tool === "SLACK" && fault.cause === "CREDENTIAL_REFUSED";
								return {
									id: `${fault.tool}-${fault.cause}`,
									title: slackRefused
										? "Slack refuses the connection"
										: connectionNoticeTitle(fault),
									detail: (
										<>
											{slackRefused ? "Refused" : "First seen"}{" "}
											<RelativeTime value={fault.openedAt} />.
											{slackRefused && " Feedback and replies cannot reach Slack."}
										</>
									),
									action: (
										<Button
											variant="outline"
											size="sm"
											render={
												destination === undefined ? (
													link("integrations")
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
							}),
							...otherFaults.map(({ title, page }) => ({
								id: title,
								title,
								action: (
									<Button
										variant="outline"
										size="sm"
										render={
											page === "sent-feedback" ? (
												<Link
													{...links.get(page)}
													search={{ destination: ["ON_WORK"], state: ["FAILED", "UNCONFIRMED"] }}
												/>
											) : (
												link(page)
											)
										}
									>
										Open {entryLabel(page)}
									</Button>
								),
							})),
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
												`${updateCount} practice updates`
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
					<OverviewStatus
						rows={rows.map(({ label, page, value, icon, issue }) => ({
							id: label,
							label,
							icon,
							link:
								page === "sent-feedback" && recentStart ? (
									<Link
										{...links.get(page)}
										search={{
											from: toUtcDayParam(recentStart),
											to: toUtcDayParam(overview.checkedAt),
											state: ["DELIVERED"],
										}}
									/>
								) : (
									link(page)
								),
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
									{label === "Reviews" && activity?.total != null && (
										<>
											{" "}
											· {activity.total} in the last 30 days
											{activity.latest && (
												<>
													{" "}
													· last one <RelativeTime value={activity.latest} tooltip={false} />
												</>
											)}
										</>
									)}
									{label === "Feedback" && overview.feedbackSent != null && (
										<> · {overview.feedbackSent} sent in the last 30 days</>
									)}
									{page === "workspace-ai-models" &&
										label === PAGE_LABELS["workspace-ai-models"] &&
										budget && (
											<>
												{" "}
												· {formatCapUsd(budget.spentUsd)} of {formatCapUsd(budget.budgetUsd)} this
												month
											</>
										)}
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
				</>
			)}
			{setupSummary}
		</PageLayout>
	);
}
