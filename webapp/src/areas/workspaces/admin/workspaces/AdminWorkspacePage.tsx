import { Link } from "@tanstack/react-router";
import { CircleCheck, CircleDashed, CircleAlert } from "lucide-react";
import type { ReactNode } from "react";

import type { AdminWorkspaceDetails, ServerInbox } from "@/api/types.gen";
import { getProviderIcon } from "@/components/icons/integration-provider-icons";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";
import { DETAIL_ROUTE } from "@/lib/provider/integration-routes";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { adminWorkspaceStatus } from "./AdminWorkspacesTable";

const FigmaSourceIcon = getProviderIcon("FIGMA");

const integrations = {
	CONNECTED: {
		label: "Connected",
		icon: CircleCheck,
		badgeVariant: "success",
		description: "Hephaestus has no open problem for this integration.",
	},
	REFUSED: {
		label: "Refused",
		icon: CircleAlert,
		badgeVariant: "destructive",
		description: "The provider refused this connection.",
	},
	PROBLEM: {
		label: "Needs attention",
		icon: CircleAlert,
		badgeVariant: "warning",
		description: "Hephaestus recorded a problem with this integration.",
	},
	DISCONNECTED: {
		label: "Disconnected",
		icon: CircleDashed,
		badgeVariant: "outline",
		description: "This integration no longer connects to the workspace.",
	},
} satisfies StatusDefs<"CONNECTED" | "REFUSED" | "PROBLEM" | "DISCONNECTED">;

function integrationStatus(integration: AdminWorkspaceDetails["integrations"][number]) {
	if (integration.refused) {
		return integrations.REFUSED;
	}
	if (integration.state === "DISCONNECTED") {
		return integrations.DISCONNECTED;
	}
	return integration.problems.length > 0 ? integrations.PROBLEM : integrations.CONNECTED;
}

export function AdminWorkspacePage({
	state,
	now,
	inboxes,
	lastFeedbackAt,
	canHandOver = false,
	onChangeBudget,
	onAppointOwner,
	budget,
	usageDetails,
	audit,
}: {
	now?: ReactNode;
	inboxes?: ServerInbox[];
	lastFeedbackAt?: Date;
	state: PanelState<{ details: AdminWorkspaceDetails }>;
	canHandOver?: boolean;
	onChangeBudget: (details: AdminWorkspaceDetails) => void;
	onAppointOwner?: () => void;
	budget?: ReactNode;
	usageDetails?: ReactNode;
	audit?: ReactNode;
}) {
	const details = state.status === "ready" ? state.details : undefined;
	const workspace = details?.workspace;
	const canOpen = workspace !== undefined && workspace.status !== "PURGED";
	const canOpenIntegrations = workspace?.status === "ACTIVE";
	return (
		<PageLayout width="focused">
			<PageHeader
				title={workspace?.displayName ?? "Workspace"}
				back={
					<PageBack
						parent={{ path: "/admin/workspaces", name: "Workspaces" }}
						alternateParent={{ path: "/admin/settings/usage", name: "Usage and budget" }}
					/>
				}
				status={workspace && <StatusBadge def={adminWorkspaceStatus(workspace)} />}
				actions={
					canOpen ? (
						<Button
							render={
								<Link
									to="/w/$workspaceSlug/admin/settings"
									params={{ workspaceSlug: workspace.workspaceSlug }}
								/>
							}
						>
							Open workspace
						</Button>
					) : undefined
				}
			/>
			{state.status === "loading" && (
				<div role="region" aria-label="Workspace details" aria-busy="true" className="space-y-5">
					<Skeleton className="h-24 w-full" aria-hidden />
					<Skeleton className="h-44 w-full" aria-hidden />
					<Skeleton className="h-24 w-full" aria-hidden />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load the workspace"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{details && (
				<>
					{now}
					<Section
						id="integrations"
						title="Integrations"
						actions={
							canOpenIntegrations ? (
								<Button
									size="sm"
									variant="outline"
									render={
										<Link
											to="/w/$workspaceSlug/admin/integrations"
											params={{ workspaceSlug: details.workspace.workspaceSlug }}
										/>
									}
								>
									Open integrations
								</Button>
							) : undefined
						}
					>
						{details.integrations.length === 0 ? (
							<DescriptionList>
								<DescriptionListRow label="Connected services">None</DescriptionListRow>
								<DescriptionListRow label="Figma plugin" icon={<FigmaSourceIcon aria-hidden />}>
									Submits boards directly for review.
								</DescriptionListRow>
							</DescriptionList>
						) : (
							<DescriptionList>
								{details.integrations.map((integration) => {
									const provider = getProviderLabel(integration.kind);
									const inbox = inboxes?.find((i) => i.provider === integration.kind);
									const Icon = getProviderIcon(integration.kind);
									const to = definitionFor(DETAIL_ROUTE, integration.kind, undefined);
									return (
										<DescriptionListRow
											key={integration.kind}
											id={`connection-${integration.kind}`}
											className="scroll-mt-20"
											label={provider}
											icon={<Icon aria-hidden />}
										>
											<div className="flex flex-wrap items-center gap-2">
												<StatusBadge def={integrationStatus(integration)} />
												{inbox?.lastEventAt && (
													<span className="text-xs">
														Last event <RelativeTime value={inbox.lastEventAt} />
													</span>
												)}
												{inbox?.syncedAt && (
													<span className="text-xs">
														Last sync <RelativeTime value={inbox.syncedAt} />
													</span>
												)}
												{inbox?.medianSeconds !== undefined && (
													<span className="text-xs">
														Median delay {inbox.medianSeconds.toFixed(1)} s
													</span>
												)}
												{integration.refused && integration.refusedSince != null && (
													<span className="text-xs text-muted-foreground">
														Reported <RelativeTime value={integration.refusedSince} />
													</span>
												)}
												{to !== undefined && canOpenIntegrations && (
													<InlineLink
														render={
															<Link
																to={to}
																params={{ workspaceSlug: details.workspace.workspaceSlug }}
															/>
														}
													>
														Manage {provider}
													</InlineLink>
												)}
											</div>
										</DescriptionListRow>
									);
								})}
								{lastFeedbackAt && (
									<DescriptionListRow label="Last feedback on work">
										<RelativeTime value={lastFeedbackAt} />
									</DescriptionListRow>
								)}
								<DescriptionListRow label="Last successful sync">
									{details.lastSuccessfulSyncAt == null ? (
										"None recorded"
									) : (
										<RelativeTime value={details.lastSuccessfulSyncAt} />
									)}
								</DescriptionListRow>
							</DescriptionList>
						)}
					</Section>
					<Section title="Shared AI models">
						{details.sharedModels.length === 0 ? (
							<p className="text-sm text-muted-foreground">
								No shared models are available to this workspace.
							</p>
						) : (
							<ul className="space-y-2 text-sm">
								{details.sharedModels.map((model) => (
									<li key={model.id} className="flex flex-wrap items-center gap-2">
										<InlineLink
											render={<Link to="/admin/settings/models" hash={`model-${model.id}`} />}
										>
											{model.name}
										</InlineLink>
										{model.refusedAt != null && <StatusBadge def={integrations.REFUSED} />}
									</li>
								))}
							</ul>
						)}
					</Section>
					<Section
						id="budget"
						title="Shared-model budget"
						actions={
							canOpen ? (
								<Button variant="outline" size="sm" onClick={() => onChangeBudget(details)}>
									Change budget
								</Button>
							) : undefined
						}
					>
						{budget}
					</Section>
					<Section
						id="owner"
						title="People"
						actions={
							onAppointOwner && (
								<Button variant="outline" size="sm" onClick={onAppointOwner}>
									Appoint owner
								</Button>
							)
						}
					>
						<DescriptionList>
							<DescriptionListRow label="Members">
								{details.workspace.memberCount}
							</DescriptionListRow>
							<DescriptionListRow label="Owner">
								{details.workspace.ownerLogin ?? "No active owner"}
								{canHandOver && (
									<InlineLink
										className="block w-fit"
										render={
											<Link
												to="/w/$workspaceSlug/admin/members"
												params={{ workspaceSlug: details.workspace.workspaceSlug }}
											/>
										}
									>
										Make someone else the owner
									</InlineLink>
								)}
							</DescriptionListRow>
							<DescriptionListRow label="Short name">
								{details.workspace.workspaceSlug}
							</DescriptionListRow>
						</DescriptionList>
					</Section>
					{usageDetails}
					{audit != null && audit !== false && <Section title="Audit log">{audit}</Section>}
				</>
			)}
		</PageLayout>
	);
}
