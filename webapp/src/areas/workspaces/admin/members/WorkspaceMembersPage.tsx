import { Link } from "@tanstack/react-router";
import type { ReactNode } from "react";
import type { PaginationLinks } from "@/components/ui/pagination";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import type { LoadState } from "@/lib/panel-state";

import type { TeamInfo } from "@/api/types.gen";
import type { WorkspaceMemberRow } from "@/areas/workspaces/admin/members/workspace-members";
import {
	type BulkMemberChange,
	WorkspaceMembersTable,
	type WorkspaceMembersTableView,
} from "@/areas/workspaces/admin/members/WorkspaceMembersTable";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import type { WorkspaceRole } from "@/lib/workspace-roles";

interface WorkspaceMembersPageProps {
	workspaceSlug: string;
	children?: ReactNode;
	viewControl?: ReactNode;
	teamDirectory?: ReactNode;
	onBulkChange?: (members: readonly WorkspaceMemberRow[], change: BulkMemberChange) => void;
	savingBulk?: boolean;
	showHidden?: boolean;
	showFormer?: boolean;
	onShowFormer?: (show: boolean) => void;
	grouped?: boolean;
	onGroup?: (grouped: boolean) => void;
	onShowHidden?: (show: boolean) => void;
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
	workspaceSlug,
	children,
	viewControl,
	teamDirectory,
	onBulkChange,
	savingBulk,
	showHidden,
	showFormer,
	onShowFormer,
	grouped,
	onGroup,
	onShowHidden,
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
				title={PAGE_LABELS.teams}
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
			{viewControl}
			{teamDirectory ??
				(state.status === "error" ? (
					<QueryErrorAlert title="We could not load members" {...state} />
				) : (
					<div className="space-y-4">
						{teamsState.status === "error" && (
							<QueryErrorAlert title="We could not load teams" {...teamsState} />
						)}
						<WorkspaceMembersTable
							workspaceSlug={workspaceSlug}
							members={members}
							onBulkChange={onBulkChange}
							savingBulk={savingBulk}
							showHidden={showHidden}
							showFormer={showFormer}
							onShowFormer={onShowFormer}
							grouped={grouped}
							onGroup={onGroup}
							onShowHidden={onShowHidden}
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
				))}
			{children}
		</PageLayout>
	);
}
