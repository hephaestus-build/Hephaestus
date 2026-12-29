import { Link } from "@tanstack/react-router";
import type { ReactNode, ReactElement } from "react";
import type { PaginationLinks } from "@/components/ui/pagination";
import type { LoadState } from "@/lib/panel-state";

import type { TeamInfo } from "@/api/types.gen";
import type { WorkspaceMemberRow } from "@/areas/workspaces/admin/members/workspace-members";
import {
	type BulkMemberChange,
	WorkspaceMembersTable,
	type WorkspaceMembersTableView,
} from "@/areas/workspaces/admin/members/WorkspaceMembersTable";
import { ManagePage } from "@/components/patterns/page/ManagePage";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import type { WorkspaceRole } from "@/lib/workspace-roles";

interface WorkspaceMembersPageProps {
	workspaceSlug: string;
	backLink?: ReactElement;
	personName?: string;
	children?: ReactNode;
	viewControl?: ReactNode;
	teamDirectory?: ReactNode;
	onBulkChange?: (members: readonly WorkspaceMemberRow[], change: BulkMemberChange) => void;
	savingBulk?: boolean;
	showChoices?: boolean;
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
	backLink,
	personName,
	children,
	viewControl,
	teamDirectory,
	onBulkChange,
	savingBulk,
	showChoices,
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
		<ManagePage
			title={personName === undefined ? "Manage people" : `Manage ${personName}`}
			backTo={{
				name: personName ?? "People",
				render: backLink ?? <Link to="/w/$workspaceSlug/people" params={{ workspaceSlug }} />,
			}}
			actions={
				<div className="flex flex-col items-start gap-1 sm:items-end">
					<InlineLink
						tone="prose"
						render={
							<Link
								to="/w/$workspaceSlug/admin/practices/review"
								params={{ workspaceSlug }}
								search={{ section: "automated-review" }}
								hash="review-scope-heading"
							/>
						}
					>
						Change review scope
					</InlineLink>
					<span className="text-xs text-muted-foreground">Members’ own settings still apply.</span>
				</div>
			}
		>
			{viewControl}
			{teamDirectory ??
				(state.status === "error" ? (
					<QueryErrorAlert title="Couldn’t load members" {...state} />
				) : (
					<div className="space-y-4">
						{teamsState.status === "error" && (
							<QueryErrorAlert title="Couldn’t load teams" {...teamsState} />
						)}
						<WorkspaceMembersTable
							single={personName !== undefined}
							workspaceSlug={workspaceSlug}
							members={members}
							onBulkChange={onBulkChange}
							savingBulk={savingBulk}
							showChoices={showChoices}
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
		</ManagePage>
	);
}
