import { PlusIcon } from "lucide-react";
import type { ComponentProps, ReactNode } from "react";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

import { WorkspaceConnectionDisconnect } from "@/modules/context/connections/WorkspaceConnectionDisconnect";
import {
	WorkspaceConnectionEntries,
	type WorkspaceConnectionEntriesProps,
} from "@/modules/context/connections/WorkspaceConnectionEntries";
import {
	WorkspaceConnectionLevel,
	type WorkspaceConnectionLevelProps,
} from "@/modules/context/connections/WorkspaceConnectionLevel";
import { WorkspaceConnectionStateNotice } from "@/modules/context/connections/WorkspaceConnectionStateNotice";
import { WorkspaceSyncHistory } from "@/modules/context/connections/WorkspaceSyncHistory";
import { WorkspaceSyncStatusHeader } from "@/modules/context/connections/WorkspaceSyncStatusHeader";
import { AddCollectionDialog } from "./AddCollectionDialog";
import {
	OUTLINE_HEADING_ID,
	WorkspaceOutlineAccess,
	type WorkspaceOutlineAccessProps,
} from "./WorkspaceOutlineAccess";

const COLLECTION = { one: "collection", many: "collections" };

type Entries = WorkspaceConnectionEntriesProps;
type AddCollections = ComponentProps<typeof AddCollectionDialog>;
// The level reads from the problem of the connection whether the key must be replaced.
type Access = Omit<WorkspaceOutlineAccessProps, "mustReplace">;

export interface WorkspaceOutlineConnectionProps extends Pick<
	WorkspaceConnectionLevelProps,
	"level" | "tool" | "account" | "pause"
> {
	/** The read of the connection. */
	state: RetainedReadState;
	/** Absent until the workspace stores a connection. */
	notice?: ComponentProps<typeof WorkspaceConnectionStateNotice>;
	/** Absent while there is no connection to sync, and while Outline is unavailable. */
	status?: ComponentProps<typeof WorkspaceSyncStatusHeader>;
	/** A problem or a pause stops the sync, so no collection says that it syncs. */
	syncStopped?: boolean;
	/** The server address and the API key. Absent while the level has nothing to manage. */
	access?: Access;
	/** What the server asks before it stores a key. It stands in the place of the access. */
	confirmation?: ReactNode;
	/** The collections that the workspace added. Absent while the connection is not active. */
	collections?: Pick<
		Entries,
		"state" | "pendingId" | "onPause" | "onResume" | "onEnd" | "onEndingChange"
	> & {
		collections: Entries["entries"];
		/** The collection that the removal dialog is open for. */
		endingId?: string;
		ending: NonNullable<Entries["ending"]>["state"];
		addOpen: boolean;
		onAddOpenChange: (open: boolean) => void;
		available: AddCollections["candidates"];
		onInclude: AddCollections["onInclude"];
	};
	/** The latest change and the conversation switches, as `ConnectionReviews` and `ConnectionConversations`. */
	reviews?: ReactNode;
	/** Absent until the workspace stores a connection. */
	history?: ComponentProps<typeof WorkspaceSyncHistory>;
	/** Absent when the connection cannot be ended here. */
	disconnect?: Omit<
		ComponentProps<typeof WorkspaceConnectionDisconnect>,
		"kind" | "managedAtProvider" | "focusAfterId"
	>;
	/** What is left to remove at the provider, as a part that renders nothing when nothing is left. */
	cleanup?: ReactNode;
}

/** The stored key works, so it stands after what the connection reads. Anything else waits for the admin. */
function keyWorks(access: Access, asksForKey: boolean) {
	return (
		access.connection !== undefined &&
		!asksForKey &&
		access.tokenState?.status !== "error" &&
		access.apiKeyStatus?.accepted !== false
	);
}

/** The Outline of a workspace: its API key, its collections and the permission to comment. */
export function WorkspaceOutlineConnection({
	state,
	notice,
	status,
	syncStopped = false,
	access,
	confirmation,
	collections,
	reviews,
	history,
	disconnect,
	cleanup,
	tool,
	...level
}: WorkspaceOutlineConnectionProps) {
	// `WorkspaceOutlineAccess` renders nothing for a connection that the operator turned off.
	// The level draws a place for each part that it gets, so it does not pass that one.
	const showsAccess =
		access !== undefined &&
		!(access.connection !== undefined && access.noActionReason === "APP_UNAVAILABLE");
	const asksForKey = notice?.problem?.action === "REPLACE_TOKEN";
	const refreshFailure = state.status === "ready" ? state.refreshFailure : undefined;
	return (
		<WorkspaceConnectionLevel
			{...level}
			tool={tool}
			loading={state.status === "loading"}
			notice={
				(state.status === "error" || refreshFailure !== undefined || notice !== undefined) && (
					<>
						{state.status === "error" && (
							<QueryErrorAlert title={`Couldn’t load the ${tool.name} connection`} {...state} />
						)}
						{refreshFailure !== undefined && (
							<QueryErrorAlert
								title={`Couldn’t refresh the ${tool.name} connection`}
								{...refreshFailure}
							/>
						)}
						{notice && <WorkspaceConnectionStateNotice {...notice} />}
					</>
				)
			}
			status={
				state.status === "loading" ? (
					<LoadingRegion label={`Loading the ${tool.name} connection…`}>
						<Skeleton className="h-5 w-56" />
					</LoadingRegion>
				) : (
					status && <WorkspaceSyncStatusHeader {...status} />
				)
			}
			reads={
				collections && (
					<>
						<WorkspaceConnectionEntries
							noun={COLLECTION}
							tool={tool.name}
							state={collections.state}
							entries={collections.collections}
							syncStopped={syncStopped}
							add={
								<Button
									variant="outline"
									size="sm"
									onClick={() => collections.onAddOpenChange(true)}
								>
									<PlusIcon data-icon="inline-start" />
									Add collections
								</Button>
							}
							pendingId={collections.pendingId}
							onPause={collections.onPause}
							onResume={collections.onResume}
							ending={
								collections.endingId === undefined
									? undefined
									: { nativeId: collections.endingId, state: collections.ending }
							}
							onEndingChange={collections.onEndingChange}
							onEnd={collections.onEnd}
						/>
						<AddCollectionDialog
							candidates={collections.available}
							open={collections.addOpen}
							onOpenChange={collections.onAddOpenChange}
							onInclude={collections.onInclude}
						/>
					</>
				)
			}
			writes={reviews}
			access={
				confirmation ??
				(showsAccess && <WorkspaceOutlineAccess {...access} mustReplace={asksForKey} />)
			}
			accessFirst={showsAccess && !keyWorks(access, asksForKey)}
			history={history && <WorkspaceSyncHistory {...history} />}
			end={
				disconnect && (
					<WorkspaceConnectionDisconnect
						{...disconnect}
						kind="OUTLINE"
						focusAfterId={OUTLINE_HEADING_ID}
					/>
				)
			}
			cleanup={cleanup}
		/>
	);
}
