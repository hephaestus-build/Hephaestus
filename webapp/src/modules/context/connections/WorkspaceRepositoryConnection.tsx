import type { ComponentProps, ReactNode } from "react";

import { rendersContent } from "@/lib/react-node";

import { WorkspaceConnectionDisconnect } from "./WorkspaceConnectionDisconnect";
import {
	WorkspaceConnectionLevel,
	type WorkspaceConnectionLevelProps,
} from "./WorkspaceConnectionLevel";
import { WorkspaceConnectionStateNotice } from "./WorkspaceConnectionStateNotice";
import { WorkspaceIntegrationErasing } from "./WorkspaceIntegrationErasing";
import { SCM_CONNECTION_HEADING_ID } from "./WorkspaceRepositoryTokenSettings";
import { WorkspaceSyncHistory } from "./WorkspaceSyncHistory";
import { WorkspaceSyncStatusHeader } from "./WorkspaceSyncStatusHeader";

/** The address of the sync history, for the link from the run that the status follows. */
export const SYNC_HISTORY_ID = "connection-sync-history";

/** What the connection of a code tool shows, whatever the tool calls its parts. */
export interface WorkspaceRepositoryConnectionProps extends Pick<
	WorkspaceConnectionLevelProps,
	"level" | "tool" | "account" | "loading" | "people" | "pause"
> {
	/** Absent until the workspace stores a connection. */
	notice?: ComponentProps<typeof WorkspaceConnectionStateNotice>;
	/** Absent where another part of the level says how the connection stands. */
	status?: ComponentProps<typeof WorkspaceSyncStatusHeader>;
	/** A problem or a pause stops the sync, so no repository or project says that it syncs. */
	syncStopped?: boolean;
	/** The data of a disconnected connection is being erased. */
	erasing?: boolean;
	/**
	 * The token, as `WorkspaceRepositoryTokenSettings`, or the confirmation that its write asks for.
	 * Absent where the tool holds the access itself.
	 */
	token?: ReactNode;
	/**
	 * The token waits for the admin: it connects again, or a problem asks for a new one. It then
	 * stands before the repositories or projects.
	 */
	tokenRequired?: boolean;
	/** The latest change and the conversation switches, as `ConnectionReviews` and `ConnectionConversations`. */
	reviews?: ReactNode;
	/** Absent until the workspace stores a connection. */
	history?: ComponentProps<typeof WorkspaceSyncHistory>;
	/** Absent when the connection cannot be ended here. */
	disconnect?: Omit<ComponentProps<typeof WorkspaceConnectionDisconnect>, "focusAfterId">;
	/** What is left to remove at the provider, as a part that renders nothing when nothing is left. */
	cleanup?: ReactNode;
}

/** The places that GitHub and GitLab fill in the same way. Each tool adds what it reads. */
export function WorkspaceRepositoryConnection({
	notice,
	status,
	erasing = false,
	token,
	tokenRequired = false,
	reviews,
	history,
	disconnect,
	next,
	...level
}: Omit<WorkspaceRepositoryConnectionProps, "syncStopped"> &
	Pick<WorkspaceConnectionLevelProps, "next" | "reads">) {
	return (
		<WorkspaceConnectionLevel
			{...level}
			notice={notice && <WorkspaceConnectionStateNotice {...notice} />}
			status={status && <WorkspaceSyncStatusHeader {...status} />}
			next={
				(erasing || rendersContent(next)) && (
					<>
						{erasing && <WorkspaceIntegrationErasing titleId={SCM_CONNECTION_HEADING_ID} />}
						{next}
					</>
				)
			}
			writes={reviews}
			access={token}
			accessFirst={tokenRequired}
			history={history && <WorkspaceSyncHistory id={SYNC_HISTORY_ID} {...history} />}
			end={
				disconnect && (
					<WorkspaceConnectionDisconnect {...disconnect} focusAfterId={SCM_CONNECTION_HEADING_ID} />
				)
			}
		/>
	);
}
