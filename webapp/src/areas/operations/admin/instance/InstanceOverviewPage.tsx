import { Link } from "@tanstack/react-router";
import type { ComponentProps, ReactNode } from "react";

import type { InstanceOverview } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import {
	OverviewAttention,
	OverviewDecisions,
	OverviewStatus,
} from "@/components/patterns/page/AdminOverview";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { formatCostUsd } from "@/lib/money";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { RecentAuthActivityCard } from "./RecentAuthActivityCard";
import { WorkspaceTotals } from "./WorkspaceTotals";

type OverviewState = PanelState<{
	overview: InstanceOverview;
	refreshFailed: boolean;
	pending: boolean;
	onRetry: () => void;
}>;

function count(value: number, singular: string, plural: string) {
	return `${formatNumber(value)} ${value === 1 ? singular : plural}`;
}

function serverFaults(overview: InstanceOverview) {
	const faults: ComponentProps<typeof OverviewAttention>["faults"][number][] = [];
	for (const fact of overview.configuration ?? []) {
		if (fact.status !== "ACTION_REQUIRED") {
			continue;
		}
		faults.push({
			id: fact.id,
			title: fact.subject,
			detail: fact.explanation,
			action: (
				<Button
					size="sm"
					variant="outline"
					render={<Link to="/admin/settings" hash="configuration" />}
				>
					View configuration
				</Button>
			),
		});
	}
	if (overview.release?.status === "FAILED") {
		faults.push({
			id: "release-check",
			title: "The release check could not finish",
			action: (
				<Button size="sm" variant="outline" render={<Link to="/admin/settings" hash="release" />}>
					Open release check
				</Button>
			),
		});
	}

	for (const model of overview.models?.refused ?? []) {
		faults.push({
			id: `model-${model.id}`,
			title: `${model.name}’s provider refuses its key`,
			detail: model.refusedAt != null && (
				<>
					Reported <RelativeTime value={model.refusedAt} />
				</>
			),
			action: (
				<Button
					size="sm"
					variant="outline"
					render={<Link to="/admin/models" hash={`model-${model.id}`} />}
				>
					Open AI models
				</Button>
			),
		});
	}
	if (overview.refusedWorkspaces != null && overview.refusedWorkspaces > 0) {
		faults.push({
			id: "connections",
			title: count(
				overview.refusedWorkspaces,
				"workspace has a refused connection",
				"workspaces have a refused connection",
			),
			action: (
				<Button
					size="sm"
					variant="outline"
					render={<Link to="/admin/workspaces" search={{ health: "refused" }} />}
				>
					Show workspaces
				</Button>
			),
		});
	}
	if (overview.feedbackToCleanUp != null && overview.feedbackToCleanUp > 0) {
		faults.push({
			id: "feedback-cleanup",
			title: "Confirm that erased text is gone from GitHub",
			action: (
				<Button
					size="sm"
					variant="outline"
					render={<Link to="/admin/feedback" hash="feedback-needs-action" />}
				>
					Open product feedback
				</Button>
			),
		});
	}
	if (overview.feedbackToRetry != null && overview.feedbackToRetry > 0) {
		faults.push({
			id: "feedback-retry",
			title: count(
				overview.feedbackToRetry,
				"message could not reach GitHub",
				"messages could not reach GitHub",
			),
			action: (
				<Button
					size="sm"
					variant="outline"
					render={<Link to="/admin/feedback" hash="feedback-needs-action" />}
				>
					Open messages
				</Button>
			),
		});
	}
	if (
		overview.email?.lastEmail?.result === "NOT_SENT" ||
		overview.email?.lastEmail?.result === "UNCONFIRMED"
	) {
		faults.push({
			id: "email",
			title:
				overview.email.lastEmail.result === "NOT_SENT"
					? "The latest email did not go out"
					: "The latest email could not be confirmed",
			detail: (
				<>
					Attempted <RelativeTime value={overview.email.lastEmail.at} />
				</>
			),
			action: (
				<Button size="sm" variant="outline" render={<Link to="/admin/settings" hash="email" />}>
					Open email settings
				</Button>
			),
		});
	}
	return faults;
}

function serverUnchecked(overview: InstanceOverview) {
	const parts = [
		[overview.configuration, "configuration"],
		[overview.release, "release"],
		[overview.email, "email"],
		[overview.workspaceCount, "workspaces"],
		[overview.refusedWorkspaces, "integrations"],
		[overview.installationsAwaitingApproval, "GitHub installations"],
		[overview.catalogUpdates, "practice catalog"],
		[overview.feedbackToCleanUp, "product feedback"],
		[overview.models, "shared models"],
		[overview.workspacesWithoutBudget, "workspace budgets"],
		[overview.recentActivity, "recent account activity"],
	];
	return parts.flatMap(([value, name]) =>
		value == null && typeof name === "string" ? [name] : [],
	);
}

export function InstanceOverviewPage({
	state,
	silentMode,
}: {
	state: OverviewState;
	silentMode: ReactNode;
}) {
	return (
		<PageLayout width="focused">
			<PageHeader title={PAGE_LABELS["instance-overview"]} />
			{silentMode}
			{state.status === "loading" && (
				<div role="region" aria-label="Server overview" aria-busy="true" className="space-y-5">
					<Skeleton className="h-20 w-full" aria-hidden />
					<Skeleton className="h-56 w-full" aria-hidden />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load the server overview"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && <OverviewFacts {...state} />}
		</PageLayout>
	);
}

function OverviewFacts({
	overview,
	refreshFailed,
	pending,
	onRetry,
}: Extract<OverviewState, { status: "ready" }>) {
	const decisions = [
		overview.installationsAwaitingApproval != null && overview.installationsAwaitingApproval > 0 ? (
			<InlineLink
				key="installations"
				render={<Link to="/admin/workspaces/access" hash="github-installations" />}
			>
				{count(
					overview.installationsAwaitingApproval,
					"GitHub installation waits",
					"GitHub installations wait",
				)}
			</InlineLink>
		) : null,
		overview.workspacesWithoutBudget != null && overview.workspacesWithoutBudget > 0 ? (
			<InlineLink
				key="budgets"
				render={<Link to="/admin/workspaces" search={{ health: "no-budget" }} />}
			>
				{count(
					overview.workspacesWithoutBudget,
					"workspace has no budget",
					"workspaces have no budget",
				)}
			</InlineLink>
		) : null,
		overview.catalogUpdates != null && overview.catalogUpdates > 0 ? (
			<InlineLink key="catalog" render={<Link to="/admin/catalog" />}>
				{count(overview.catalogUpdates, "catalog update", "catalog updates")}
			</InlineLink>
		) : null,
		overview.release?.status === "UPDATE_AVAILABLE" ? (
			<InlineLink key="release" render={<Link to="/admin/settings" hash="release" />}>
				A new version is available
			</InlineLink>
		) : null,
	].filter((decision) => decision !== null);
	const signIn = overview.configuration?.find((fact) => fact.id === "auth.login-provider");
	const {
		configuration,
		email,
		models,
		workspaceCount,
		activeWorkspaces,
		visibleMemberships,
		membershipsWithheld,
		recentActivity,
	} = overview;
	const unchecked = "Could not check";
	const configurationStatus =
		configuration?.some((fact) => fact.status === "ACTION_REQUIRED") === true
			? "Needs attention"
			: "Checks passed";
	let signInStatus = unchecked;
	if (signIn?.status === "SATISFIED") {
		signInStatus = "Available";
	} else if (signIn?.status === "ACTION_REQUIRED") {
		signInStatus = "Needs attention";
	}
	const emailStatus = email?.configured === true ? "Configured" : "Not configured";
	return (
		<>
			<OverviewAttention
				faults={serverFaults(overview)}
				unchecked={serverUnchecked(overview)}
				checkedAt={overview.checkedAt}
				refreshFailed={refreshFailed}
				retrying={pending}
				onRetry={onRetry}
				statusNote="Use your monitoring to check server uptime and backups."
			/>
			{decisions.length > 0 && (
				<OverviewDecisions>
					<ul className="flex flex-wrap gap-x-4 gap-y-2 text-sm">
						{decisions.map((decision) => (
							<li key={decision.key}>{decision}</li>
						))}
					</ul>
				</OverviewDecisions>
			)}
			{workspaceCount != null &&
				activeWorkspaces != null &&
				visibleMemberships != null &&
				membershipsWithheld != null && (
					<WorkspaceTotals
						state={{
							status: "ready",
							workspaceCount,
							activeWorkspaces,
							visibleMemberships,
							membershipsWithheld,
						}}
					/>
				)}
			<OverviewStatus
				rows={[
					{
						id: "release",
						label: (
							<InlineLink render={<Link to="/admin/settings" hash="release" />}>Version</InlineLink>
						),
						value: overview.release?.running.version ?? "Could not check",
					},
					{
						id: "configuration",
						label: (
							<InlineLink render={<Link to="/admin/settings" hash="configuration" />}>
								Configuration
							</InlineLink>
						),
						value: configuration == null ? unchecked : configurationStatus,
					},
					{
						id: "sign-in",
						label: <InlineLink render={<Link to="/admin/settings/sign-in" />}>Sign-in</InlineLink>,
						value: signInStatus,
					},
					{
						id: "models",
						label: (
							<InlineLink render={<Link to="/admin/models/usage" />}>Shared AI models</InlineLink>
						),
						value:
							models == null ? (
								"Could not check"
							) : (
								<>
									{models.configured === 0
										? "No shared models"
										: count(models.configured, "model", "models")}
									{models.confirmedCostUsd != null && (
										<> · {formatCostUsd(models.confirmedCostUsd)} confirmed this month</>
									)}
									{models.costUnavailable === true && <> · Some cost is unavailable</>}
									{models.confirmedCostUsd == null && <> · Could not check cost</>}
								</>
							),
					},
					{
						id: "email",
						label: (
							<InlineLink render={<Link to="/admin/settings" hash="email" />}>Email</InlineLink>
						),
						value: email == null ? unchecked : emailStatus,
					},
				]}
			/>
			{recentActivity != null && (
				<RecentAuthActivityCard state={{ status: "ready", events: recentActivity }} />
			)}
		</>
	);
}
