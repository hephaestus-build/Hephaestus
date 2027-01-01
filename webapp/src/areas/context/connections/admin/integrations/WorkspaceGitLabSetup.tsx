import type { ReactNode } from "react";

import {
	LevelHeader,
	type LevelHeaderProps,
} from "@/components/patterns/details/drawer/LevelHeader";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { DrawerBody } from "@/components/ui/drawer";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { LoadState } from "@/lib/panel-state";

import { GitLabSetupSkeleton } from "./gitlab-setup/GitLabSetupSkeleton";

export interface WorkspaceGitLabSetupProps {
	level: Pick<LevelHeaderProps, "nested" | "path">;
	/** What the level adds, as its button on the list says it. */
	title: string;
	/** The name of the tool, as the catalog gives it. */
	tool: string;
	/** Takes focus when a step, or a failed read, takes the control that had it. */
	headingId: string;
	/** The read of what the workspace can connect. */
	setup: LoadState;
	/** The server of the new connection. Absent until the read has it. */
	serverUrl?: string;
	/**
	 * The steps, as `GitLabConnectSteps` with the same `headingId`. They load when the setup opens, so
	 * the level takes them as its content and does not import them.
	 */
	children?: ReactNode;
}

/** The level that connects one more GitLab group: its server, and the token, group and project steps. */
export function WorkspaceGitLabSetup({
	level,
	title,
	tool,
	headingId,
	setup,
	serverUrl,
	children,
}: WorkspaceGitLabSetupProps) {
	const retryRef = useFocusOnLeave(headingId);
	if (setup.status === "ready" && serverUrl !== undefined) {
		return (
			<>
				<LevelHeader {...level} current={title} description={`${tool} · ${serverUrl}`} />
				<DrawerBody className="space-y-4">{children}</DrawerBody>
			</>
		);
	}
	return (
		<>
			<LevelHeader {...level} current={title} />
			<DrawerBody>
				<h3 id={headingId} tabIndex={-1} className="sr-only">
					{title}
				</h3>
				{setup.status === "error" ? (
					<QueryErrorAlert title={`Couldn’t load ${tool} setup`} {...setup} retryRef={retryRef} />
				) : (
					<GitLabSetupSkeleton />
				)}
			</DrawerBody>
		</>
	);
}
