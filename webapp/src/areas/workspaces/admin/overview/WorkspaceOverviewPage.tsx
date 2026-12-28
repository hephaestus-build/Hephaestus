import { Link } from "@tanstack/react-router";
import { CircleCheck } from "lucide-react";

import type { WorkspaceOverview } from "@/api/types.gen";
import { connectionNoticeTitle } from "@/areas/delivery/notices/connection-notice-title";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { workspaceAdminEntries } from "@/lib/commands/admin-pages";
import { memberEntries } from "@/lib/commands/member-pages";
import { entryLabel, PAGE_LABELS, type PageId } from "@/lib/navigation-labels";
import { DETAIL_ROUTE } from "@/lib/provider/integration-routes";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { andList } from "@/lib/text";

import { overviewSetupSteps } from "./overview-setup";

type OverviewState =
	| { status: "loading" }
	| { status: "error"; error: unknown }
	| { status: "ready"; overview: WorkspaceOverview; refreshFailed?: boolean };

interface WorkspaceOverviewPageProps {
	workspaceSlug: string;
	state: OverviewState;
	onRetry: () => void;
	retrying?: boolean;
	member?: boolean;
	setupHidden?: boolean;
	onHideSetup?: () => void;
}

const reviewFaults = {
	QUEUE_STALLED: "Reviews are waiting and none finished in the last hour",
	QUEUE_HELD_FOR_BUDGET: "Reviews are waiting for an AI budget",
	NO_MODEL: "A practice needs a review model",
	UNOFFERED_CAPABILITIES: "A model lacks tools that a practice needs",
	UNCAPTURABLE_READS: "A practice cannot read the evidence it needs",
	NOTHING_IN_SCOPE: "The review scope excludes all available work or people",
} satisfies Partial<Record<NonNullable<WorkspaceOverview["reviews"]>["faults"][number], string>>;

function overviewRows({ reviews, feedback, models, integrations }: WorkspaceOverview) {
	return [
		{
			label: "Reviews",
			page: "all-reviews",
			value: reviews?.automatic ? "On automatically" : reviews?.onRequest ? "On request" : "Off",
			known: reviews != null,
		},
		{
			label: "Feedback",
			page: "sent-feedback",
			value: feedback?.paused
				? "Sending outside Hephaestus is stopped"
				: feedback?.automatic
					? feedback.workCopyEnabled
						? "Automatic · copies on the work"
						: "Automatic · no copies on the work"
					: feedback?.onRequest
						? "On request"
						: "Feedback is stopped",
			known: feedback != null,
		},
		{
			label: "Chat",
			page: "workspace-ai-models",
			value: models?.chatReady ? "A model is ready" : "No model is ready",
			known: models != null,
		},
		{
			label: PAGE_LABELS.integrations,
			page: "integrations",
			value: integrations?.connected.length
				? andList.format(integrations.connected.map((tool) => getProviderLabel(tool)))
				: "None connected",
			known: integrations != null,
		},
		{
			label: PAGE_LABELS["workspace-ai-models"],
			page: "workspace-ai-models",
			value: models?.budgetReached
				? "Budget reached"
				: models?.reviewNeedsBudget
					? "Choose a budget"
					: models?.reviewReady
						? "A review model is ready"
						: "No review model is ready",
			known: models != null,
		},
	] as const;
}

export function WorkspaceOverviewPage({
	workspaceSlug,
	state,
	onRetry,
	retrying = false,
	member = true,
	setupHidden,
	onHideSetup,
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
	const rows = overview ? overviewRows(overview) : [];
	const { reviews, feedback, models, integrations } = overview ?? {};
	const unchecked: string[] = rows.filter(({ known }) => !known).map(({ label }) => label);
	if (overview && overview.commentDeliveryFailed == null) {
		unchecked.push("comment delivery");
	}
	if (overview && overview.silentMode == null) {
		unchecked.push("server silent mode");
	}
	if (overview && (overview.practicesChosen == null || overview.firstReviewAvailable == null)) {
		unchecked.push("setup");
	}
	if (overview && overview.pendingPracticeUpdates == null) {
		unchecked.push("practice updates");
	}
	const externalStopped = overview?.silentMode === true || feedback?.paused === true;
	const feedbackStopped = feedback != null && !feedback.automatic && !feedback.onRequest;
	const steps = overviewSetupSteps(overview).filter(({ page }) => member || page !== "my-reviews");
	const connectionFaults = integrations?.faults ?? [];
	const otherFaults = [
		...(overview?.commentDeliveryFailed === true
			? [
					{
						title: "Hephaestus could not post feedback on the work",
						page: member ? ("sent-feedback" as const) : ("integrations" as const),
					},
				]
			: []),
		...(reviews?.faults ?? []).flatMap((code) =>
			code === "QUEUE_HELD_FOR_BUDGET" && (models?.budgetReached || models?.unpricedUsage)
				? []
				: [
						{
							title: definitionFor(reviewFaults, code, "A review needs attention"),
							page:
								code === "NO_MODEL"
									? ("workspace-ai-models" as const)
									: code === "QUEUE_HELD_FOR_BUDGET"
										? ("workspace-ai-usage" as const)
										: ("all-reviews" as const),
						},
					],
		),
		...(models?.budgetReached || models?.unpricedUsage
			? [
					{
						title: models.budgetReached
							? "The AI budget is used up"
							: "Unpriced calls block the AI budget",
						page: "workspace-ai-usage" as const,
					},
				]
			: []),
		...(models?.reviewUnavailable || models?.chatUnavailable
			? [
					{
						title:
							models.reviewUnavailable && models.chatUnavailable
								? "Assigned review and chat models are unavailable"
								: models.reviewUnavailable
									? "An assigned review model is unavailable"
									: "An assigned chat model is unavailable",
						page: "workspace-ai-models" as const,
					},
				]
			: []),
	];
	const hasFaults = connectionFaults.length + otherFaults.length > 0;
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
					{!setupHidden && steps.some(({ done }) => done !== true) && (
						<Section
							title="Get started"
							actions={
								onHideSetup && (
									<Button variant="ghost" size="sm" onClick={onHideSetup}>
										Hide
									</Button>
								)
							}
						>
							<ol className="divide-y rounded-lg border px-4">
								{steps.map(({ label, page, done }, index) => (
									<li key={page} className="flex items-center gap-3 py-3 text-sm">
										<span className="grid size-5 shrink-0 place-items-center text-muted-foreground">
											{done ? (
												<CircleCheck size={16} aria-label="Done" />
											) : (
												<span aria-hidden>{index + 1}</span>
											)}
										</span>
										<InlineLink render={link(page)}>{label}</InlineLink>
										{page === "review-settings" && done && (
											<InlineLink
												tone="muted"
												render={
													<Link
														{...links.get("review-settings")}
														search={{ section: "past-work" }}
													/>
												}
												className="ms-auto"
											>
												Review recent work
											</InlineLink>
										)}
									</li>
								))}
							</ol>
						</Section>
					)}
					<Section title="Needs an admin">
						{state.status === "ready" && state.refreshFailed && (
							<Alert variant="warning">
								<AlertTitle>Could not refresh the overview</AlertTitle>
								<AlertDescription>
									Last checked <RelativeTime value={overview.checkedAt} />
								</AlertDescription>
								<AlertDescription>
									<Button variant="outline" size="sm" onClick={onRetry} pending={retrying}>
										Try again
									</Button>
								</AlertDescription>
							</Alert>
						)}
						{hasFaults && (
							<ul className="divide-y rounded-lg border px-4">
								{connectionFaults.map((fault) => {
									const destination = definitionFor(DETAIL_ROUTE, fault.tool, undefined);
									return (
										<li
											key={`${fault.tool}-${fault.cause}`}
											className="flex flex-wrap items-center justify-between gap-2 py-3 text-sm"
										>
											<div>
												<p className="font-medium">{connectionNoticeTitle(fault)}</p>
												<p className="text-muted-foreground">
													Opened <RelativeTime value={fault.openedAt} />
												</p>
											</div>
											<Button
												variant="outline"
												size="sm"
												render={
													destination !== undefined ? (
														<Link to={destination} params={{ workspaceSlug }} />
													) : (
														link("integrations")
													)
												}
											>
												Open {getProviderLabel(fault.tool)}
											</Button>
										</li>
									);
								})}
								{otherFaults.map(({ title, page }) => (
									<li
										key={title}
										className="flex flex-wrap items-center justify-between gap-2 py-3 text-sm"
									>
										<p className="font-medium">{title}</p>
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
									</li>
								))}
							</ul>
						)}
						{unchecked.length > 0 ? (
							<Alert variant="warning">
								<AlertTitle>Could not check {andList.format(unchecked)}</AlertTitle>
								<AlertDescription>
									<Button variant="outline" size="sm" onClick={onRetry} pending={retrying}>
										Try again
									</Button>
								</AlertDescription>
							</Alert>
						) : (
							!hasFaults &&
							state.status === "ready" &&
							!state.refreshFailed && (
								<Alert>
									<CircleCheck aria-hidden />
									<AlertTitle>Nothing needs an admin</AlertTitle>
									<AlertDescription>
										Checked <RelativeTime value={overview.checkedAt} />
									</AlertDescription>
								</Alert>
							)
						)}
						{(externalStopped || feedbackStopped) && (
							<p className="text-sm font-medium">
								{overview.silentMode === true
									? "Server silent mode stops feedback outside Hephaestus."
									: externalStopped
										? "Feedback outside Hephaestus is stopped."
										: "Feedback is stopped."}
							</p>
						)}
					</Section>
					{(overview.pendingPracticeUpdates ?? 0) > 0 && (
						<Section title="To decide">
							<InlineLink render={link("practice-updates")}>
								{overview.pendingPracticeUpdates}{" "}
								{overview.pendingPracticeUpdates === 1 ? "practice update" : "practice updates"}
							</InlineLink>
						</Section>
					)}
					<Section title="How it stands">
						<dl className="divide-y rounded-lg border px-4 text-sm">
							{rows.map(({ label, page, value, known }) => (
								<div key={label} className="grid gap-1 py-3 sm:grid-cols-[10rem_1fr]">
									<dt>
										<InlineLink
											render={link(
												label === "Chat" && member
													? "ask-hephaestus"
													: page === "sent-feedback" && !member
														? "review-settings"
														: page,
											)}
										>
											{label}
										</InlineLink>
									</dt>
									<dd className="text-muted-foreground">
										{known ? value : "Could not check"}
										{label === "Feedback" && feedback?.pause && (
											<>
												{" "}
												· {feedback.pause.by && <>by {feedback.pause.by} </>}
												<RelativeTime value={feedback.pause.at} />
											</>
										)}
									</dd>
								</div>
							))}
						</dl>
					</Section>
				</>
			)}
		</PageLayout>
	);
}
