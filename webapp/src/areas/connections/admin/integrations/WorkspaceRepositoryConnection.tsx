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
	"level" | "tool" | "account"
> {
	/** Absent until the workspace stores a connection. */
	notice?: ComponentProps<typeof WorkspaceConnectionStateNotice>;
	status: ComponentProps<typeof WorkspaceSyncStatusHeader>;
	/** The data of a disconnected connection is being erased. */
	erasing?: boolean;
	/**
	 * The token, as `WorkspaceRepositoryTokenSettings`, or the confirmation that its write asks for.
	 * Absent where the tool holds the access itself.
	 */
	token?: ReactNode;
	/** The tool refuses the token, so it stands before everything else. */
	tokenRequired?: boolean;
	/** The permission to comment and the latest change, as `ConnectionReviews`. */
	reviews?: ReactNode;
	/** Absent until the workspace stores a connection. */
	history?: ComponentProps<typeof WorkspaceSyncHistory>;
	/** Absent when the connection cannot be ended here. */
	disconnect?: Omit<ComponentProps<typeof WorkspaceConnectionDisconnect>, "focusAfterId">;
	/** What is left to remove at the provider. */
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
	cleanup,
	next,
	reads,
	...level
}: WorkspaceRepositoryConnectionProps & Pick<WorkspaceConnectionLevelProps, "next" | "reads">) {
	return (
		<WorkspaceConnectionLevel
			{...level}
			notice={notice && <WorkspaceConnectionStateNotice {...notice} />}
			status={<WorkspaceSyncStatusHeader {...status} />}
			next={
				(erasing || tokenRequired || rendersContent(next)) && (
					<>
						{erasing && <WorkspaceIntegrationErasing titleId={SCM_CONNECTION_HEADING_ID} />}
						{tokenRequired && token}
						{next}
					</>
				)
			}
			reads={reads}
			writes={reviews}
			access={!tokenRequired && token}
			history={history && <WorkspaceSyncHistory id={SYNC_HISTORY_ID} {...history} />}
			end={
				(disconnect !== undefined || rendersContent(cleanup)) && (
					<>
						{disconnect && (
							<WorkspaceConnectionDisconnect
								{...disconnect}
								focusAfterId={SCM_CONNECTION_HEADING_ID}
							/>
						)}
						{cleanup}
					</>
				)
			}
		/>
	);
}
