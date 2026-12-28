import { Link } from "@tanstack/react-router";
import type { ComponentProps, ReactNode } from "react";

import type { InstanceOverview, WorkspaceConnectionFault } from "@/api/types.gen";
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
import { Item, ItemActions, ItemContent, ItemGroup, ItemTitle } from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { formatCostUsd } from "@/lib/money";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import {
	APP_INSTALLATION_PROVIDER_LABEL,
	APP_INSTALLATIONS_LABEL,
} from "@/lib/provider/app-installations";
import { getProviderLabel } from "@/lib/provider/provider-labels";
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
				<Button size="sm" variant="outline" render={<Link to="/admin" hash="configuration" />}>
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
				<Button size="sm" variant="outline" render={<Link to="/admin" hash="release" />}>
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
		const byService = new Map<string, WorkspaceConnectionFault[]>();
		for (const connection of overview.refusedConnections ?? []) {
			const group = byService.get(connection.kind) ?? [];
			group.push(connection);
			byService.set(connection.kind, group);
		}
		faults.push({
			id: "connections",
			title: count(
				overview.refusedWorkspaces,
				"workspace has a refused connection",
				"workspaces have a refused connection",
			),
			detail: [...byService].map(([kind, connections]) => (
				<span className="mt-1 block space-y-0.5" key={kind}>
					<span className="font-medium">{getProviderLabel(kind)}</span>
					{connections.map((connection) => (
						<span className="block" key={connection.workspaceId}>
							<InlineLink
								render={
									<Link
										to="/admin/workspaces/$workspaceId"
										params={{ workspaceId: String(connection.workspaceId) }}
										hash={`connection-${kind}`}
									/>
								}
							>
								{connection.workspaceName}
							</InlineLink>
							{connection.since != null && (
								<>
									{" "}
									· Reported <RelativeTime value={connection.since} />
								</>
							)}
						</span>
					))}
				</span>
			)),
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
	const owners = overview.ownerlessWorkspaces ?? [];
	if (owners.length > 0) {
		faults.push({
			id: "ownerless",
			title: count(
				owners.length,
				"workspace has no active owner",
				"workspaces have no active owner",
			),
			detail: owners.map(({ id, name }, index) => (
				<span key={id}>
					{index > 0 && " · "}
					<InlineLink
						render={
							<Link
								to="/admin/workspaces/$workspaceId"
								params={{ workspaceId: String(id) }}
								hash="owner"
							/>
						}
					>
						{name}
					</InlineLink>
				</span>
			)),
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
		[overview.installationsAwaitingApproval, APP_INSTALLATIONS_LABEL],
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
	readiness,
}: {
	state: OverviewState;
	silentMode: ReactNode;
	readiness?: ReactNode;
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
			{readiness}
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
			<Decision
				key="installations"
				title={count(
					overview.installationsAwaitingApproval,
					`${APP_INSTALLATION_PROVIDER_LABEL} installation waits`,
					`${APP_INSTALLATION_PROVIDER_LABEL} installations wait`,
				)}
				action={
					<Button
						size="sm"
						variant="outline"
						render={<Link to="/admin/workspaces/access" hash="github-installations" />}
					>
						Review installations
					</Button>
				}
			/>
		) : null,
		overview.workspacesWithoutBudget != null && overview.workspacesWithoutBudget > 0 ? (
			<Decision
				key="budgets"
				title={count(
					overview.workspacesWithoutBudget,
					"workspace has no budget",
					"workspaces have no budget",
				)}
				action={
					<Button
						size="sm"
						variant="outline"
						render={<Link to="/admin/workspaces" search={{ health: "no-budget" }} />}
					>
						Choose budgets
					</Button>
				}
			/>
		) : null,
		overview.catalogUpdates != null && overview.catalogUpdates > 0 ? (
			<Decision
				key="catalog"
				title={count(overview.catalogUpdates, "catalog update", "catalog updates")}
				action={
					<Button size="sm" variant="outline" render={<Link to="/admin/catalog" />}>
						Review catalog updates
					</Button>
				}
			/>
		) : null,
		overview.release?.status === "UPDATE_AVAILABLE" ? (
			<Decision
				key="release"
				title="A new version is available"
				action={
					<Button size="sm" variant="outline" render={<Link to="/admin" hash="release" />}>
						Review release
					</Button>
				}
			/>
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
			/>
			{decisions.length > 0 && (
				<OverviewDecisions>
					<ItemGroup variant="outline" render={<ul />}>
						{decisions}
					</ItemGroup>
				</OverviewDecisions>
			)}
			<OverviewStatus
				rows={[
					{
						id: "release",
						label: "Release",
						link: <Link to="/admin" hash="release" />,
						value: overview.release?.running.version ?? "Could not check",
					},
					{
						id: "configuration",
						label: "Configuration readiness",
						link: <Link to="/admin" hash="configuration" />,
						value: configuration == null ? unchecked : configurationStatus,
					},
					{
						id: "sign-in",
						label: "Sign-in",
						link: <Link to="/admin/settings/sign-in" />,
						value: signInStatus,
					},
					{
						id: "models",
						label: "Shared AI models",
						link: <Link to="/admin/models" />,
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
						label: "Email",
						link: <Link to="/admin/settings" hash="email" />,
						value: email == null ? unchecked : emailStatus,
					},
				]}
			/>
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
			{recentActivity != null && (
				<RecentAuthActivityCard state={{ status: "ready", events: recentActivity }} />
			)}
		</>
	);
}

function Decision({ title, action }: { title: string; action: ReactNode }) {
	return (
		<Item render={<li />} variant="row">
			<ItemContent>
				<ItemTitle>{title}</ItemTitle>
			</ItemContent>
			<ItemActions>{action}</ItemActions>
		</Item>
	);
}
