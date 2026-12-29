import { Link } from "@tanstack/react-router";
import { Button } from "@/components/ui/button";
import type { PaginationLinks } from "@/components/ui/pagination";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import type { LoadState } from "@/lib/panel-state";

import type { TeamInfo } from "@/api/types.gen";
import type { WorkspaceMemberRow } from "@/areas/workspaces/admin/members/workspace-members";
import {
	WorkspaceMembersTable,
	type WorkspaceMembersTableView,
} from "@/areas/workspaces/admin/members/WorkspaceMembersTable";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import type { WorkspaceRole } from "@/lib/workspace-roles";

interface WorkspaceMembersPageProps {
	invitation?:
		| { status: "loading" }
		| { status: "error"; retry: () => void }
		| {
				status: "ready";
				pending: boolean;
				copy?: (() => void) | undefined;
				replace: () => void;
				revoke: () => void;
		  };
	workspaceSlug: string;
	members: WorkspaceMemberRow[];
	rowCount: number;
	teams: TeamInfo[];
	state: LoadState;
	teamsState: LoadState;
	/** The rows shown are the previous search's while this one loads. */
	updating?: boolean;
	onToggleHidden?: (accountId: string, hidden: boolean) => void;
	onRoleChange?: (member: WorkspaceMemberRow, role: WorkspaceRole, trigger: HTMLElement) => void;
	assignableRoles?: readonly WorkspaceRole[];
	pendingRoleAccountId?: string;
	providerLabel?: string;
	onFollowProvider?: (member: WorkspaceMemberRow) => void;
	pendingFollowAccountId?: string;
	onRemove?: (member: WorkspaceMemberRow, trigger: HTMLElement) => void;
	removingAccountIds?: ReadonlySet<string>;
	onAddBack?: (member: WorkspaceMemberRow, trigger: HTMLElement) => void;
	readerAccountId?: string;
	view: WorkspaceMembersTableView;
	onViewChange: (patch: Partial<WorkspaceMembersTableView>) => void;
	pageLinks: PaginationLinks;
}

export function WorkspaceMembersPage({
	invitation,
	workspaceSlug,
	members,
	rowCount,
	teams,
	state,
	teamsState,
	updating,
	onToggleHidden,
	onRoleChange,
	assignableRoles,
	pendingRoleAccountId,
	providerLabel,
	onFollowProvider,
	pendingFollowAccountId,
	onRemove,
	removingAccountIds,
	onAddBack,
	readerAccountId,
	view,
	onViewChange,
	pageLinks,
}: WorkspaceMembersPageProps) {
	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS.members}
				description={
					<>
						Review scope determines whose work Hephaestus can review. Members’ own settings still
						apply.{" "}
						<InlineLink
							render={
								<Link
									to="/w/$workspaceSlug/admin/practices/review"
									params={{ workspaceSlug }}
									search={{ section: "automated-review" }}
									hash="review-scope-heading"
								/>
							}
						>
							Change in review settings
						</InlineLink>
					</>
				}
			/>
			{invitation && (
				<section className="space-y-2 rounded-lg border p-4" aria-label="Workspace invitation">
					<h2 className="font-medium">Invite people</h2>
					{invitation.status === "loading" && <p role="status">Loading invitation…</p>}
					{invitation.status === "error" && (
						<>
							<p>We could not load the invitation.</p>
							<Button variant="outline" onClick={invitation.retry}>
								Retry invitation
							</Button>
						</>
					)}
					{invitation.status === "ready" && (
						<>
							<p className="text-sm text-muted-foreground">
								Anyone who signs in with the link can join as a member. Links expire after 30 days.
								If you remove a member, the link stops working for everyone. You can create a new
								link here.
							</p>
							<div className="flex flex-wrap gap-2">
								{invitation.copy && (
									<Button disabled={invitation.pending} onClick={invitation.copy}>
										Copy link
									</Button>
								)}
								<Button
									disabled={invitation.pending}
									variant="outline"
									data-agent-confirm={
										invitation.copy
											? "Replaces the invitation link and stops the current link for everyone."
											: "Creates a link that lets people join this workspace."
									}
									onClick={invitation.replace}
								>
									{invitation.copy ? "Replace link" : "Create invitation link"}
								</Button>
								{invitation.copy && (
									<Button
										disabled={invitation.pending}
										variant="outline"
										data-agent-confirm="Revokes the workspace invitation link for everyone."
										onClick={invitation.revoke}
									>
										Revoke link
									</Button>
								)}
							</div>
						</>
					)}
				</section>
			)}
			{state.status === "error" ? (
				<QueryErrorAlert title="We could not load members" {...state} />
			) : (
				<div className="space-y-4">
					{teamsState.status === "error" && (
						<QueryErrorAlert title="We could not load teams" {...teamsState} />
					)}
					<WorkspaceMembersTable
						members={members}
						rowCount={rowCount}
						teams={teams}
						loading={state.status === "loading"}
						updating={updating}
						onToggleHidden={onToggleHidden}
						onRoleChange={onRoleChange}
						assignableRoles={assignableRoles}
						pendingRoleAccountId={pendingRoleAccountId}
						providerLabel={providerLabel}
						onFollowProvider={onFollowProvider}
						pendingFollowAccountId={pendingFollowAccountId}
						onRemove={onRemove}
						removingAccountIds={removingAccountIds}
						onAddBack={onAddBack}
						readerAccountId={readerAccountId}
						view={view}
						onViewChange={onViewChange}
						pageLinks={pageLinks}
					/>
				</div>
			)}
		</PageLayout>
	);
}
