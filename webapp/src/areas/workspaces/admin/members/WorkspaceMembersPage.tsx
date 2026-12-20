import { Link } from "@tanstack/react-router";
import { BookUser } from "lucide-react";
import type { ComponentProps, ReactElement } from "react";

import type { TeamInfo } from "@/api/types.gen";
import type { WorkspaceMemberRow } from "@/areas/workspaces/admin/members/workspace-members";
import {
	WorkspaceMembersTable,
	type WorkspaceMembersTableView,
} from "@/areas/workspaces/admin/members/WorkspaceMembersTable";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import type { WorkspaceRole } from "@/lib/workspace-roles";

interface WorkspaceMembersPageProps {
	workspaceSlug: string;
	members: WorkspaceMemberRow[];
	rowCount: number;
	teams: TeamInfo[];
	loading: boolean;
	/** The rows shown are the previous search's while this one loads. */
	updating?: boolean;
	error?: unknown;
	onRetry?: () => void;
	retryPending: boolean;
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
	teamsError?: unknown;
	teamsRetrying: boolean;
	onRetryTeams?: () => void;
	view: WorkspaceMembersTableView;
	onViewChange: (patch: Partial<WorkspaceMembersTableView>) => void;
	renderPageLink: (page: number, props: ComponentProps<"a">) => ReactElement;
}

export function WorkspaceMembersPage({
	workspaceSlug,
	members,
	rowCount,
	teams,
	loading,
	updating,
	error,
	onRetry,
	retryPending,
	teamsError,
	teamsRetrying,
	onRetryTeams,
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
	renderPageLink,
}: WorkspaceMembersPageProps) {
	return (
		<PageLayout>
			<PageHeader
				icon={<BookUser />}
				title="Members"
				description={
					<>
						Browse workspace members, filter by team, change their roles, and remove them. Review
						scope shows who is in scope for reviews. Each person’s own settings still decide whether
						Hephaestus reviews their work.{" "}
						<Link
							to="/w/$workspaceSlug/admin/practices/review"
							params={{ workspaceSlug }}
							search={{ section: "automated-review" }}
							hash="review-scope-heading"
							className="underline underline-offset-4"
						>
							Change in review settings
						</Link>
					</>
				}
			/>
			{error == null ? (
				<div className="space-y-4">
					{teamsError != null && (
						<QueryErrorAlert
							error={teamsError}
							title="We could not load teams"
							onRetry={onRetryTeams}
							pending={teamsRetrying}
						/>
					)}
					<WorkspaceMembersTable
						members={members}
						rowCount={rowCount}
						teams={teams}
						loading={loading}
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
						renderPageLink={renderPageLink}
					/>
				</div>
			) : (
				<QueryErrorAlert
					error={error}
					title="We could not load members"
					pending={retryPending}
					onRetry={onRetry}
				/>
			)}
		</PageLayout>
	);
}
