import { Link } from "@tanstack/react-router";
import type { PaginationLinks } from "@/components/ui/pagination";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import type { LoadState } from "@/lib/panel-state";

import type {
	MemberAccessRow,
	WorkspaceMemberRow,
} from "@/areas/organizations/membership/admin/members/workspace-members";
import {
	WorkspaceInvitation,
	type WorkspaceInvitationState,
} from "@/areas/organizations/membership/admin/members/WorkspaceInvitation";
import {
	type MemberTeam,
	WorkspaceMembersTable,
	type WorkspaceMembersTableView,
	type WorkspaceMembersTableProps,
} from "@/areas/organizations/membership/admin/members/WorkspaceMembersTable";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import type { WorkspaceRole } from "@/domain/workspaces/workspace-roles";

interface WorkspaceMembersPageProps extends Pick<WorkspaceMembersTableProps, "identityLabels"> {
	invitation?: WorkspaceInvitationState;
	workspaceSlug: string;
	members: WorkspaceMemberRow[];
	rowCount: number;
	teams: MemberTeam[];
	state: LoadState;
	teamsState: LoadState;
	/** The rows shown are the previous search's while this one loads. */
	updating?: boolean;
	onToggleHidden?: (accountId: string, hidden: boolean) => void;
	onRoleChange?: (member: MemberAccessRow, role: WorkspaceRole, trigger: HTMLElement) => void;
	assignableRoles?: readonly WorkspaceRole[];
	hasRoster?: boolean;
	onFollowProvider?: (member: MemberAccessRow) => void;
	pendingFollowAccountId?: string;
	onRemove?: (member: MemberAccessRow, trigger: HTMLElement) => void;
	pendingAccountIds?: ReadonlySet<string>;
	onAddBack?: (member: MemberAccessRow, trigger: HTMLElement) => void;
	readerAccountId?: string;
	view: WorkspaceMembersTableView;
	onViewChange: (patch: Partial<WorkspaceMembersTableView>) => void;
	pageLinks: PaginationLinks;
}

export function WorkspaceMembersPage({
	identityLabels,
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
	hasRoster,
	onFollowProvider,
	pendingFollowAccountId,
	onRemove,
	pendingAccountIds,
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
			{invitation && <WorkspaceInvitation invitation={invitation} />}
			{state.status === "error" ? (
				<QueryErrorAlert title="We could not load members" {...state} />
			) : (
				<div className="space-y-4">
					{teamsState.status === "error" && (
						<QueryErrorAlert title="We could not load teams" {...teamsState} />
					)}
					<WorkspaceMembersTable
						identityLabels={identityLabels}
						members={members}
						rowCount={rowCount}
						teams={teams}
						loading={state.status === "loading"}
						updating={updating}
						onToggleHidden={onToggleHidden}
						onRoleChange={onRoleChange}
						assignableRoles={assignableRoles}
						hasRoster={hasRoster}
						onFollowProvider={onFollowProvider}
						pendingFollowAccountId={pendingFollowAccountId}
						onRemove={onRemove}
						pendingAccountIds={pendingAccountIds}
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
