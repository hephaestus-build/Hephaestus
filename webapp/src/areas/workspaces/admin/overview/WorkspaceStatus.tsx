import { Link } from "@tanstack/react-router";
import type { ReactElement, ReactNode } from "react";
import { getProviderIcon } from "@/components/icons/integration-provider-icons";

import type { WorkspaceOverview } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";

import { OverviewAttention } from "@/components/patterns/page/AdminOverview";
import { definitionFor } from "@/components/patterns/status/status-def";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";

import { workspaceAdminEntries } from "@/lib/commands/admin-pages";
import { entryLabel, type PageId } from "@/lib/navigation-labels";
import { connectionNoticeTitle } from "@/lib/provider/connection-notice-title";
import { DETAIL_ROUTE } from "@/lib/provider/integration-routes";
import { getProviderLabel } from "@/lib/provider/provider-labels";

export type WorkspaceOverviewState =
	| { status: "loading" }
	| { status: "error"; error: unknown }
	| { status: "ready"; overview: WorkspaceOverview; refreshFailed?: boolean };

interface DeliveryWindow {
	from?: string;
	to?: string;
	utcDates?: true;
}

type DeliverySearch = DeliveryWindow & {
	destination: "ON_WORK"[];
	state: ("FAILED" | "UNCONFIRMED")[];
};

export interface WorkspaceStatusProps {
	workspaceSlug: string;
	state: WorkspaceOverviewState;
	onRetry: () => void;
	retrying?: boolean;
	setupDetails?: ReactNode;
	deliveryWindow?: DeliveryWindow;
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

const reviewFaults = {
	QUEUE_STALLED: {
		title: "Reviews are waiting. None finished in the past hour.",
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
	"workspace-ai-models": "Choose models",
	"workspace-ai-usage": "Open usage",
	"sent-feedback": "Open delivery failures",
} satisfies Partial<Record<PageId, string>>;

function uncheckedParts(overview: WorkspaceOverview, feedbackSupported: boolean) {
	const unchecked: string[] = [];
	const { reviews, feedback, models, integrations } = overview;
	if (reviews?.automatic == null || reviews.onRequest == null) {
		unchecked.push("Reviews");
	}
	if (
		feedbackSupported &&
		(feedback?.paused == null || feedback.automatic == null || feedback.onRequest == null)
	) {
		unchecked.push("Feedback");
	}
	if (models?.reviewReady == null || models.chatReady == null) {
		unchecked.push("AI models");
	}
	if (!integrations) {
		unchecked.push("Integrations");
	}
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
	const budgetReason =
		models?.unpricedUsage === true
			? "Unpriced calls block the AI budget"
			: "Choose a budget for reviews";
	if (budgetBlocked || models?.reviewNeedsBudget === true) {
		faults.push({
			title: budgetReached ? "The AI budget is used up" : budgetReason,
			page: "workspace-ai-usage",
		});
	}
	const reviewUnavailable = models?.reviewUnavailable === true;
	const chatUnavailable = models?.chatUnavailable === true || models?.chatReady === false;
	if (reviewUnavailable && chatUnavailable) {
		faults.push({
			title: "Review and chat models are unavailable",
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
	const Provider = getProviderIcon(fault.tool);
	const slackRefused = fault.tool === "SLACK" && fault.cause === "CREDENTIAL_REFUSED";
	return {
		id: `${fault.tool}-${fault.cause}`,
		warning: fault.cause === "CREDENTIAL_EXPIRING",
		title: (
			<span className="inline-flex items-center gap-2">
				<Provider aria-hidden className="size-4 shrink-0" />
				{connectionNoticeTitle(fault)}
			</span>
		),
		detail: slackRefused ? (
			"Feedback and Mentor replies cannot reach Slack."
		) : (
			<>
				First seen <RelativeTime value={fault.openedAt} />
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
	window: DeliveryWindow | undefined,
	link: (page: PageId, search?: DeliverySearch) => ReactElement,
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
	const search: DeliverySearch = {
		...window,
		destination: ["ON_WORK"],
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
	pause,
	reviewsOff,
	integrationAttention,
	silentMode,
	settings,
	integrations,
}: {
	feedback?: string | null;
	pause?: NonNullable<WorkspaceOverview["feedback"]>["pause"];
	reviewsOff: boolean;
	integrationAttention: boolean;
	silentMode?: boolean;
	settings: ReactElement;
	integrations: ReactElement;
}) {
	return (
		<>
			{integrationAttention && (
				<InlineLink tone="prose" render={integrations}>
					Check integration status
				</InlineLink>
			)}
			{feedback != null && (
				<span className="block">
					<span>{feedback}</span>{" "}
					{pause && (
						<>
							{" "}
							{pause.by !== undefined && <>by {pause.by} </>}
							<RelativeTime value={pause.at} /> ·{" "}
						</>
					)}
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

export function WorkspaceStatus({
	workspaceSlug,
	state,
	onRetry,
	retrying = false,

	setupDetails,
	deliveryWindow,

	additionalUnchecked,
	checkingDetails = false,
	integrationNeedsAttention = false,
	feedbackSupported = true,
	setupComplete = false,
}: WorkspaceStatusProps) {
	const link = statusLink(workspaceSlug);
	const overview = state.status === "ready" ? state.overview : undefined;
	const unchecked = overview
		? [...uncheckedParts(overview, feedbackSupported), ...(additionalUnchecked ?? [])]
		: [];
	const feedbackStopped = stoppedFeedback(overview, feedbackSupported);

	const updates = overview?.practiceUpdates;
	const updateCount = updates?.total ?? 0;
	const setupOpen =
		setupDetails === undefined ? overview?.firstReviewAvailable === false : !setupComplete;
	const reviewsStopped =
		overview?.reviews?.automatic === false && overview.reviews.onRequest === false;
	const connectionFaults = overview?.integrations?.faults ?? [];
	const refreshFailed = state.status === "ready" && state.refreshFailed === true;
	const problems = overview ? workspaceFaults(overview) : [];
	const needsAttention = [
		refreshFailed,
		unchecked.length,
		updateCount,
		reviewsStopped,
		feedbackStopped,
		integrationNeedsAttention,
		connectionFaults.length,
		problems.length,
	].some(Boolean);
	if (setupComplete && !needsAttention) {
		return null;
	}
	return (
		<div className="grid gap-3">
			{!setupComplete && setupDetails}
			{overview && (
				<OverviewAttention
					checkedAt={overview.checkedAt}
					unchecked={unchecked}
					retrying={retrying}
					refreshFailed={refreshFailed}
					onRetry={onRetry}
					allClear={
						!setupComplete &&
						!setupOpen &&
						!reviewsStopped &&
						feedbackStopped == null &&
						!checkingDetails &&
						!integrationNeedsAttention
					}
					statusNote={
						<WorkspaceStatusNote
							feedback={feedbackStopped}
							pause={overview.feedback?.pause}
							reviewsOff={reviewsStopped && !setupOpen}
							integrationAttention={integrationNeedsAttention && connectionFaults.length === 0}
							silentMode={overview.silentMode}
							settings={link("review-settings")}
							integrations={link("integrations")}
						/>
					}
					decisions={
						updateCount > 0
							? [
									{
										id: "practice-updates",
										title:
											updateCount === 1 ? (
												<span>
													Practice update · <strong>{updates?.name ?? "One practice"}</strong>
												</span>
											) : (
												`${updateCount} catalog updates`
											),
										action: (
											<Button variant="outline" size="sm" render={link("practice-updates")}>
												{updateCount === 1 ? "Review update" : "Review updates"}
											</Button>
										),
									},
								]
							: []
					}
					faults={[
						...connectionFaults.map((fault) =>
							repairConnection(fault, workspaceSlug, link("integrations")),
						),
						...problems.map((fault) => repairFault(fault, deliveryWindow, link)),
					]}
				/>
			)}
		</div>
	);
}

function statusLink(workspaceSlug: string) {
	const entries = workspaceAdminEntries({ workspaceSlug, isOwner: false });
	const links = new Map(entries.flatMap(({ pages }) => pages.map(({ id, link }) => [id, link])));
	return function renderLink(page: PageId, search?: DeliverySearch) {
		if (page === "practice-setup") {
			return <Link to="/w/$workspaceSlug/admin/practices" params={{ workspaceSlug }} />;
		}
		if (page === "practice-updates") {
			return <Link to="/w/$workspaceSlug/admin/practices/releases" params={{ workspaceSlug }} />;
		}
		return <Link {...links.get(page)} search={search} />;
	};
}
