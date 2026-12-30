import { Link } from "@tanstack/react-router";
import {
	Building2,
	CheckIcon,
	LockIcon,
	Settings,
	TriangleAlert,
	UnplugIcon,
	UserRoundPlus,
	XIcon,
} from "lucide-react";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";

import type { AdminWorkspaceView } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	definitionFor,
	type StatusDef,
	type StatusDefs,
} from "@/components/patterns/status/status-def";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button, buttonVariants } from "@/components/ui/button";
import {
	TableSkeleton,
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { providerGrammar } from "@/integrations/items/grammar";
import { SourceLabel } from "@/integrations/items/SourceLabel";
import { asDate, formatDate } from "@/lib/dates";
import { hasText } from "@/lib/text";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

export interface AdminWorkspacesTableProps {
	workspaces: AdminWorkspaceView[];
	state: RetainedReadState;
	hasSearch: boolean;
	/** Opens the appointment of an owner for an active or closed workspace that has none. */
	onAppointOwner: (workspace: AdminWorkspaceView) => void;
}

const grammar = providerGrammar({ kinds: [] });

function WorkspaceAccount({ workspace }: { workspace: AdminWorkspaceView }) {
	if (!hasText(workspace.accountLogin)) {
		return null;
	}
	const source = grammar.source({ provider: workspace.providerType });
	return (
		<div className="flex flex-wrap items-center gap-x-1.5 text-xs font-normal text-muted-foreground">
			{source.mark && <SourceLabel source={source} />}
			<bdi className="wrap-anywhere">{workspace.accountLogin}</bdi>
		</div>
	);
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

function isClosed(workspace: AdminWorkspaceView) {
	return workspace.status === "SUSPENDED" && workspace.closingAt !== undefined;
}

/** A suspended workspace that is not closed is first resumed in its administration. */
function needsOwner(workspace: AdminWorkspaceView) {
	return !workspace.hasOwner && (workspace.status === "ACTIVE" || isClosed(workspace));
}

function formatCreatedAt(value: AdminWorkspaceView["createdAt"]): string {
	const date = asDate(value);
	return date ? formatDate(date) : "–";
}

const SKELETON_COLUMNS = ["w-28", "w-24", "w-16", "w-20", "w-8", "w-20", null];

function WorkspacesTableHeader() {
	return (
		<TableHeader>
			<TableRow>
				<TableHead scope="col">Name</TableHead>
				<TableHead scope="col">Short name</TableHead>
				<TableHead scope="col">Status</TableHead>
				<TableHead scope="col">Owner</TableHead>
				<TableHead scope="col" className="text-right">
					Members
				</TableHead>
				<TableHead scope="col">Created</TableHead>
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
	onAppointOwner,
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

	const ownerless = workspaces.filter(needsOwner).length;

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
						<TableRow key={ws.id}>
							<TableCell className="font-medium">
								{ws.displayName}
								<WorkspaceAccount workspace={ws} />
							</TableCell>
							<TableCell className="font-mono text-xs text-muted-foreground">
								{ws.workspaceSlug}
							</TableCell>
							<TableCell>
								<StatusBadge
									def={
										isClosed(ws)
											? CLOSED_WORKSPACE_DEF
											: definitionFor(WORKSPACE_STATUS_DEFS, ws.status)
									}
									wrap
								/>
							</TableCell>
							<TableCell className="text-muted-foreground">
								{ws.hasOwner || ws.status === "PURGED" ? (
									(ws.ownerLogin ?? "—")
								) : (
									<Badge variant="warning">No active owner</Badge>
								)}
							</TableCell>
							<TableCell numeric>{ws.memberCount}</TableCell>
							<TableCell className="text-sm whitespace-nowrap text-muted-foreground">
								{formatCreatedAt(ws.createdAt)}
							</TableCell>
							<TableCell className="text-right">
								{ws.status === "PURGED" ? (
									<span className="text-sm text-muted-foreground">Available when active</span>
								) : (
									<div className="flex justify-end gap-2">
										{needsOwner(ws) && (
											<Button
												variant="outline"
												size="sm"
												aria-label={`Appoint owner of ${ws.displayName}`}
												onClick={() => onAppointOwner(ws)}
											>
												<UserRoundPlus aria-hidden />
												Appoint owner
											</Button>
										)}
										{/* A suspended workspace's administration offers only its resume and deletion. */}
										<Link
											to="/w/$workspaceSlug/admin/settings"
											params={{ workspaceSlug: ws.workspaceSlug }}
											aria-label={`Open administration of ${ws.displayName}`}
											className={buttonVariants({ variant: "outline", size: "sm" })}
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
