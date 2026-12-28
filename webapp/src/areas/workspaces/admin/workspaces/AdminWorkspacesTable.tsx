import { Link } from "@tanstack/react-router";
import {
	Building2,
	CheckIcon,
	LockIcon,
	Settings,
	TriangleAlert,
	UnplugIcon,
	XIcon,
} from "lucide-react";
import type { ReactNode } from "react";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";

import type {
	AdminWorkspaceLlmUsage,
	AdminWorkspaceView,
	WorkspaceOperationalStatus,
} from "@/api/types.gen";
import { purseCap, unchosenState } from "@/areas/ai-models/admin/usage/usage-utils";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	definitionFor,
	type StatusDef,
	type StatusDefs,
} from "@/components/patterns/status/status-def";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { buttonVariants } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import {
	TableSkeleton,
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { asDate, formatDate } from "@/lib/dates";
import { formatCapUsd, formatCostUsd } from "@/lib/money";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { FEWER_THAN_SMALLEST } from "@/lib/small-counts";
import { hasText } from "@/lib/text";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

export interface AdminWorkspacesTableProps {
	workspaces: AdminWorkspaceView[];
	state: RetainedReadState;
	hasSearch: boolean;
	operationalStatus?: WorkspaceOperationalStatus[] | null;
	usage?: AdminWorkspaceLlmUsage[] | null;
}

type WorkspaceStatus = AdminWorkspaceView["status"];

/**
 * A workspace's status in words, keyed on the wire's enum so a status the server adds fails the build
 * here rather than reaching an admin as a constant name.
 */
export const WORKSPACE_STATUS_DEFS = {
	ACTIVE: {
		label: "Active",
		icon: CheckIcon,
		badgeVariant: "secondary",
		description: "The workspace is active.",
	},
	SUSPENDED: {
		label: "Suspended",
		icon: LockIcon,
		badgeVariant: "destructive",
		description: "The workspace is suspended.",
	},
	PURGED: {
		label: "Being deleted",
		icon: XIcon,
		badgeVariant: "destructive",
		description: "The workspace is being deleted.",
	},
} satisfies StatusDefs<WorkspaceStatus>;

/** A suspended workspace whose GitHub App is gone. Nobody can resume it, so it shows its own status. */
const CLOSED_WORKSPACE_DEF: StatusDef = {
	label: "Closed",
	icon: UnplugIcon,
	badgeVariant: "destructive",
	description: "The GitHub App was uninstalled, so nobody can resume the workspace here.",
};

export function adminWorkspaceStatus(workspace: AdminWorkspaceView) {
	return isClosed(workspace)
		? CLOSED_WORKSPACE_DEF
		: definitionFor(WORKSPACE_STATUS_DEFS, workspace.status);
}

function isClosed(workspace: AdminWorkspaceView) {
	return workspace.status === "SUSPENDED" && workspace.closingAt !== undefined;
}

/** A suspended workspace that is not closed is first resumed in its administration. */
export function canAppointWorkspaceOwner(workspace: AdminWorkspaceView) {
	return !workspace.hasOwner && (workspace.status === "ACTIVE" || isClosed(workspace));
}

function formatCreatedAt(value: AdminWorkspaceView["createdAt"]): string {
	const date = asDate(value);
	return date ? formatDate(date) : "–";
}

const SKELETON_COLUMNS = [
	"w-28",
	"w-24",
	"w-16",
	"w-14",
	"w-20",
	"w-8",
	"w-20",
	"w-24",
	"w-20",
	"w-20",
	null,
];

function WorkspacesTableHeader() {
	return (
		<TableHeader>
			<TableRow>
				<TableHead scope="col">Name</TableHead>
				<TableHead scope="col">Short name</TableHead>
				<TableHead scope="col">Status</TableHead>
				<TableHead scope="col">Provider</TableHead>
				<TableHead scope="col">Owner</TableHead>
				<TableHead scope="col" className="text-right">
					Members
				</TableHead>
				<TableHead scope="col">Created</TableHead>
				<TableHead scope="col">Connections</TableHead>
				<TableHead scope="col">Last successful sync</TableHead>
				<TableHead scope="col">Shared budget this month</TableHead>
				<TableHead scope="col" className="text-right">
					<span className="sr-only">Actions</span>
				</TableHead>
			</TableRow>
		</TableHeader>
	);
}

/**
 * Metadata only: a workspace's content is reached through its administration or a user view, never
 * listed here.
 */
export function AdminWorkspacesTable({
	workspaces,
	state,
	hasSearch,
	operationalStatus,
	usage,
}: AdminWorkspacesTableProps) {
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load workspaces" {...state} />;
	}
	if (state.status === "loading") {
		return (
			<Table bordered aria-busy aria-label="Workspaces">
				<WorkspacesTableHeader />
				<TableSkeleton columns={SKELETON_COLUMNS} />
			</Table>
		);
	}
	const { refreshFailure } = state;
	const refreshAlert = refreshFailure !== undefined && (
		<QueryErrorAlert title="These workspaces may be out of date" {...refreshFailure} />
	);
	if (workspaces.length === 0) {
		return (
			<>
				{refreshAlert}
				<div className="flex flex-col items-center gap-2 py-12 text-center text-muted-foreground">
					<Building2 className="size-8" aria-hidden />
					<p className="text-sm">
						{hasSearch ? "No workspaces match your search" : "No workspaces yet"}
					</p>
				</div>
			</>
		);
	}

	const ownerless = workspaces.filter(canAppointWorkspaceOwner).length;
	const statusById = new Map(operationalStatus?.map((row) => [row.workspaceId, row]));
	const usageBySlug = new Map(usage?.map((row) => [row.workspaceSlug, row]));

	return (
		<>
			{refreshAlert}
			{ownerless > 0 && (
				<Alert variant="warning">
					<TriangleAlert aria-hidden />
					<AlertTitle>
						{ownerless === 1
							? "1 workspace has no active owner"
							: `${ownerless} workspaces have no active owner`}
					</AlertTitle>
					<AlertDescription>
						{ownerless === 1
							? "Nobody can delete it or change who owns it. Appoint one of its current members as the owner."
							: "Nobody can delete them or change who owns them. Appoint a current member of each as its owner."}
					</AlertDescription>
				</Alert>
			)}
			<Table bordered aria-label="Workspaces">
				<WorkspacesTableHeader />
				<TableBody>
					{workspaces.map((ws) => (
						<TableRow key={ws.id} className="relative">
							<TableCell className="font-medium">
								<InlineLink
									className="after:absolute after:inset-0"
									render={
										<Link
											to="/admin/workspaces/$workspaceId"
											params={{ workspaceId: String(ws.id) }}
										/>
									}
								>
									{ws.displayName}
								</InlineLink>
							</TableCell>
							<TableCell className="font-mono text-xs text-muted-foreground">
								{ws.workspaceSlug}
							</TableCell>
							<TableCell>
								<StatusBadge def={adminWorkspaceStatus(ws)} wrap />
							</TableCell>
							<TableCell>
								{hasText(ws.providerType) ? (
									<Badge variant="outline">
										{getProviderLabel(ws.providerType, "Another provider")}
									</Badge>
								) : (
									<span className="text-muted-foreground">—</span>
								)}
							</TableCell>
							<TableCell className="text-muted-foreground">
								{ws.hasOwner || ws.status === "PURGED" ? (
									(ws.ownerLogin ?? "—")
								) : (
									<Badge variant="warning">No active owner</Badge>
								)}
							</TableCell>
							<TableCell numeric>{ws.memberCount ?? FEWER_THAN_SMALLEST}</TableCell>
							<TableCell className="text-sm whitespace-nowrap text-muted-foreground">
								{formatCreatedAt(ws.createdAt)}
							</TableCell>
							<WorkspaceOperationalCells
								status={operationalStatus === null ? null : statusById.get(ws.id)}
								usage={usage === null ? null : usageBySlug.get(ws.workspaceSlug)}
							/>
							<TableCell className="text-right">
								{ws.status === "PURGED" ? (
									<span className="text-sm text-muted-foreground">Available when active</span>
								) : (
									<div className="flex justify-end gap-2">
										{/* A suspended workspace's administration offers only its resume and deletion. */}
										<Link
											to="/w/$workspaceSlug/settings"
											params={{ workspaceSlug: ws.workspaceSlug }}
											aria-label={`Open administration of ${ws.displayName}`}
											className={buttonVariants({
												variant: "outline",
												size: "sm",
												className: "relative z-10",
											})}
										>
											<Settings aria-hidden />
											Open administration
										</Link>
									</div>
								)}
							</TableCell>
						</TableRow>
					))}
				</TableBody>
			</Table>
		</>
	);
}

function WorkspaceOperationalCells({
	status,
	usage,
}: {
	status?: WorkspaceOperationalStatus | null;
	usage?: AdminWorkspaceLlmUsage | null;
}) {
	const emptyStatus = status === null ? "Could not check" : "—";
	const sync = status?.lastSuccessfulSyncAt;
	let budget: ReactNode = usage === null ? "Could not check" : "—";
	if (usage != null) {
		const shared = purseCap(usage, "SHARED");
		let limit = unchosenState(shared.choice) === null ? "No limit" : "No budget chosen";
		if (shared.capUsd != null) {
			limit = `of ${formatCapUsd(shared.capUsd)}`;
		}
		budget = (
			<>
				<span className="tabular-nums">{formatCostUsd(shared.spendUsd)} confirmed</span>
				<p className="text-muted-foreground">{limit}</p>
				{shared.verdict === "UNVERIFIABLE" && (
					<p className="text-muted-foreground">Some cost is unknown</p>
				)}
			</>
		);
	}
	let connections: ReactNode = emptyStatus;
	let lastSync: ReactNode = emptyStatus;
	if (status != null) {
		lastSync = sync == null ? "None recorded" : <RelativeTime value={sync} />;
		connections =
			status.integrations.length === 0 ? (
				"None"
			) : (
				<ul>
					{status.integrations.map((connection) => (
						<li key={connection.kind}>
							{getProviderLabel(connection.kind)}
							{connection.refused && " · Refused"}
							{!connection.refused && connection.state === "DISCONNECTED" && " · Disconnected"}
							{!connection.refused &&
								connection.state === "ACTIVE" &&
								connection.problems.length > 0 &&
								" · Needs attention"}
						</li>
					))}
				</ul>
			);
	}
	return (
		<>
			<TableCell>{connections}</TableCell>
			<TableCell>{lastSync}</TableCell>
			<TableCell>{budget}</TableCell>
		</>
	);
}
