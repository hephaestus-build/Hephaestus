import type { ComponentProps } from "react";

import { AddEntryForm } from "@/modules/context/connections/AddEntryForm";
import {
	WorkspaceConnectionEntries,
	type WorkspaceConnectionEntriesProps,
} from "@/modules/context/connections/WorkspaceConnectionEntries";
import {
	WorkspaceRepositoryConnection,
	type WorkspaceRepositoryConnectionProps,
} from "@/modules/context/connections/WorkspaceRepositoryConnection";
import { WorkspaceGitHubReconnect } from "./WorkspaceGitHubReconnect";

const REPOSITORY = { one: "repository", many: "repositories" };

type Entries = WorkspaceConnectionEntriesProps;

export interface WorkspaceGitHubConnectionProps extends WorkspaceRepositoryConnectionProps {
	/** The repositories that the workspace reads. Absent while the connection has none to show. */
	repositories?: Pick<
		Entries,
		"state" | "entries" | "pendingId" | "onAct" | "onEndingChange" | "onEnd"
	> & {
		/** An installation of the GitHub App chooses its repositories in GitHub. A token connection chooses them here. */
		chosenInGitHub: boolean;
		/** The repository that the removal dialog is open for. */
		endingId?: string;
		ending: NonNullable<Entries["ending"]>["state"];
		onAdd: ComponentProps<typeof AddEntryForm>["onAdd"];
	};
	/** Where the installation is managed in GitHub. Absent for a token connection. */
	installationUrl?: string;
	/** The way back to a disconnected installation of the GitHub App. */
	reconnect?: ComponentProps<typeof WorkspaceGitHubReconnect>;
}

/** One GitHub organization or account of a workspace: its repositories, its access and its reviews. */
export function WorkspaceGitHubConnection({
	repositories,
	installationUrl,
	reconnect,
	status,
	syncStopped,
	...connection
}: WorkspaceGitHubConnectionProps) {
	return (
		<WorkspaceRepositoryConnection
			{...connection}
			// The step that connects again says that GitHub is disconnected. A failed read still shows.
			status={reconnect && status?.state.status !== "error" ? undefined : status}
			next={reconnect && <WorkspaceGitHubReconnect {...reconnect} />}
			reads={
				repositories && (
					<div className="space-y-4">
						<WorkspaceConnectionEntries
							noun={REPOSITORY}
							tool="GitHub"
							state={repositories.state}
							entries={repositories.entries}
							syncStopped={syncStopped}
							chosenInTool={
								repositories.chosenInGitHub ? { manageUrl: installationUrl } : undefined
							}
							pendingId={repositories.pendingId}
							onAct={repositories.onAct}
							ending={
								repositories.endingId === undefined
									? undefined
									: { nativeId: repositories.endingId, state: repositories.ending }
							}
							onEndingChange={repositories.onEndingChange}
							onEnd={repositories.onEnd}
						/>
						{!repositories.chosenInGitHub && repositories.state.status === "ready" && (
							<AddEntryForm
								noun={REPOSITORY.one}
								example="octocat/hello-world"
								onAdd={repositories.onAdd}
							/>
						)}
					</div>
				)
			}
		/>
	);
}
