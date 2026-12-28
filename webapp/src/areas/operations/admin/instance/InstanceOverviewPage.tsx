import { Link } from "@tanstack/react-router";
import type { ComponentProps, ReactNode } from "react";

import type { InstanceOverview, WorkspaceConnectionFault } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { OverviewAttention, OverviewDecisions } from "@/components/patterns/page/AdminOverview";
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
import { reviewHoldReasons } from "@/lib/review-flow";
import { RecentAuthActivityCard } from "./RecentAuthActivityCard";
import { reviewHealth, ServerNow, type OperationsState } from "./ServerNow";

type OverviewState = PanelState<{
	overview: InstanceOverview;
	refreshFailed: boolean;
	pending: boolean;
	onRetry: () => void;
}>;

function count(value: number, singular: string, plural: string) {
	return `${formatNumber(value)} ${value === 1 ? singular : plural}`;
}

function serverFaults(overview: InstanceOverview, operations: OperationsState) {
	const faults: ComponentProps<typeof OverviewAttention>["faults"][number][] = [];
	if (operations.status === "ready") {
		const held = operations.operations.workspaces.filter((w) => w.holds.length > 0);
		if (held.length > 0) {
			faults.push({
				id: "held",
				title: count(
					held.length,
					"workspace has reviews on hold",
					"workspaces have reviews on hold",
				),
				detail: held.slice(0, 3).map((w) => (
					<span className="block" key={w.workspaceId}>
						<InlineLink
							render={
								<Link
									to="/admin/workspaces/$workspaceId"
									params={{ workspaceId: String(w.workspaceId) }}
								/>
							}
						>
							{w.name}
						</InlineLink>
						{" · "}
						{w.holds.map((h) => reviewHoldReasons[h.cause]).join(", ")}
						{w.holds[0]?.oldest && (
							<>
								{" "}
								· <RelativeTime value={w.holds[0].oldest} />
							</>
						)}
					</span>
				)),
				action: (
					<Button
						size="sm"
						variant="outline"
						render={<Link to="/admin/workspaces" search={{ reviews: "stuck" }} />}
					>
						Show paused reviews
					</Button>
				),
			});
		}
	}
	for (const model of overview.models?.refused ?? []) {
		faults.push({
			id: `model-${model.id}`,
			title: `The provider rejected the API key for ${model.name}`,
			detail: model.refusedAt != null && (
				<>
					Reported <RelativeTime value={model.refusedAt} />
				</>
			),
			action: (
				<Button
					size="sm"
					variant="outline"
					render={<Link to="/admin/settings/models" hash={`model-${model.id}`} />}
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
	if (
		overview.email?.lastEmail?.result === "NOT_SENT" ||
		overview.email?.lastEmail?.result === "UNCONFIRMED"
	) {
		faults.push({
			id: "email",
			title:
				overview.email.lastEmail.result === "NOT_SENT"
					? "The latest email wasn’t sent"
					: "Delivery of the latest email is unconfirmed",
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
	const owners = overview.ownerlessWorkspaces ?? [];
	if (owners.length > 0) {
		faults.push({
			id: "ownerless",
			warning: true,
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
	return faults;
}

function serverUnchecked(overview: InstanceOverview) {
	const parts = [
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
	operations,
	readiness,
	activity,
}: {
	state: OverviewState;
	operations: OperationsState;
	readiness?: ReactNode;
	activity?: ReactNode;
}) {
	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS["instance-overview"]} />
			{state.status === "loading" && (
				<div role="region" aria-label="Server overview" aria-busy="true" className="space-y-5">
					<Skeleton className="h-20 w-full" aria-hidden />
					<Skeleton className="h-56 w-full" aria-hidden />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="Couldn’t load the server overview"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<OverviewAttention
					faults={serverFaults(state.overview, operations)}
					allClear={
						state.overview.installationsAwaitingApproval === 0 &&
						state.overview.workspacesWithoutBudget === 0 &&
						state.overview.feedbackToCleanUp === 0 &&
						state.overview.feedbackToRetry === 0 &&
						state.overview.catalogUpdates === 0 &&
						operations.status === "ready" &&
						!reviewHealth(
							operations.operations.workspaces,
							operations.operations.stages,
							operations.operations.asOf,
						).issue &&
						operations.operations.inboxes.every((i) => i.failed === 0) &&
						operations.operations.models.every((m) => m.failed === 0)
					}
					unchecked={serverUnchecked(state.overview)}
					checkedAt={state.overview.checkedAt}
					refreshFailed={state.refreshFailed}
					retrying={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && <Decisions overview={state.overview} />}
			<ServerNow state={operations} />
			{activity}
			{state.status === "ready" && <OverviewFacts overview={state.overview} />}
			{readiness}
		</PageLayout>
	);
}

function Decisions({ overview }: { overview: InstanceOverview }) {
	const reports = (overview.feedbackToCleanUp ?? 0) + (overview.feedbackToRetry ?? 0);
	const decisions = [
		overview.installationsAwaitingApproval != null && overview.installationsAwaitingApproval > 0 ? (
			<Decision
				key="installations"
				title={count(
					overview.installationsAwaitingApproval,
					`${APP_INSTALLATION_PROVIDER_LABEL} installation needs approval`,
					`${APP_INSTALLATION_PROVIDER_LABEL} installations need approval`,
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
					"workspace needs a budget",
					"workspaces need a budget",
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
		reports > 0 ? (
			<Decision
				key="feedback"
				title={count(reports, "report needs attention", "reports need attention")}
				action={
					<Button
						size="sm"
						variant="outline"
						render={<Link to="/admin/feedback" hash="feedback-needs-action" />}
					>
						Open product feedback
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
	].filter((decision) => decision !== null);
	return decisions.length > 0 ? (
		<OverviewDecisions>
			<ItemGroup variant="outline" render={<ul />}>
				{decisions}
			</ItemGroup>
		</OverviewDecisions>
	) : null;
}

function OverviewFacts({ overview }: { overview: InstanceOverview }) {
	const signIn = overview.configuration?.find((fact) => fact.id === "auth.login-provider");
	const { email, models, workspaceCount, activeWorkspaces, visibleMemberships, recentActivity } =
		overview;
	const unchecked = "Couldn’t check";
	let signInStatus = unchecked;
	if (signIn?.status === "SATISFIED") {
		signInStatus = "Available";
	} else if (signIn?.status === "ACTION_REQUIRED") {
		signInStatus = "Needs attention";
	}
	const emailStatus = email?.configured === true ? "Configured" : "Not configured";

	return (
		<RecentAuthActivityCard
			state={{ status: "ready", events: recentActivity ?? [] }}
			overview={
				<dl className="grid content-start gap-3 text-sm tabular-nums">
					{workspaceCount != null && activeWorkspaces != null && (
						<div className="flex justify-between gap-3">
							<dt>
								<InlineLink render={<Link to="/admin/workspaces" />}>Workspaces</InlineLink>
							</dt>
							<dd>
								{activeWorkspaces} active of {workspaceCount}
							</dd>
						</div>
					)}
					{visibleMemberships != null && (
						<div className="flex justify-between gap-3">
							<dt>Workspace memberships</dt>
							<dd>{formatNumber(visibleMemberships)}</dd>
						</div>
					)}
					<div className="flex justify-between gap-3">
						<dt>
							<InlineLink render={<Link to="/admin/settings/sign-in" />}>Sign-in</InlineLink>
						</dt>
						<dd>{signInStatus}</dd>
					</div>
					<div className="flex justify-between gap-3">
						<dt>
							<InlineLink render={<Link to="/admin/settings" hash="email" />}>Email</InlineLink>
						</dt>
						<dd>{email == null ? unchecked : emailStatus}</dd>
					</div>
					<div className="flex justify-between gap-3">
						<dt>
							<InlineLink render={<Link to="/admin/settings/models" />}>
								Shared AI models
							</InlineLink>
						</dt>
						<dd>{models == null ? unchecked : formatNumber(models.configured)}</dd>
					</div>
					{models && (
						<div className="flex justify-between gap-3">
							<dt>
								<InlineLink render={<Link to="/admin/settings/usage" />}>
									Confirmed this month
								</InlineLink>
							</dt>
							<dd>
								{models.confirmedCostUsd == null
									? unchecked
									: formatCostUsd(models.confirmedCostUsd)}
							</dd>
						</div>
					)}
					{models?.costUnavailable === true && (
						<p className="text-muted-foreground">Some costs are unavailable</p>
					)}
				</dl>
			}
			unavailable={recentActivity == null}
		/>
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
