import { PlusIcon } from "lucide-react";
import type { ComponentProps } from "react";

import { Button } from "@/components/ui/button";

import {
	WorkspaceConnectionEntries,
	type WorkspaceConnectionEntriesProps,
} from "@/modules/context/connections/WorkspaceConnectionEntries";
import {
	WorkspaceRepositoryConnection,
	type WorkspaceRepositoryConnectionProps,
} from "@/modules/context/connections/WorkspaceRepositoryConnection";
import { AddProjectsDialog } from "./AddProjectsDialog";

const PROJECT = { one: "project", many: "projects" };

/** Before Hephaestus reads each new project of the group, the admin says so. */
const FOLLOW_NEW = {
	title: "Add new projects from the group?",
	description:
		"From now on, Hephaestus adds the projects that it finds in the group, also projects created later. A project that you paused or removed is not added again. Members of the new projects join the workspace after the next sync.",
	action: "Add new projects",
};

type Entries = WorkspaceConnectionEntriesProps;
type AddProjects = ComponentProps<typeof AddProjectsDialog>;

export interface WorkspaceGitLabConnectionProps extends WorkspaceRepositoryConnectionProps {
	/** The projects of the group that the workspace reads. Absent while the connection has none to show. */
	projects?: Pick<
		Entries,
		| "state"
		| "entries"
		| "pendingId"
		| "onPause"
		| "onResume"
		| "onAct"
		| "onEndingChange"
		| "onEnd"
	> & {
		/** Whether Hephaestus adds the projects that the group gets later. Absent until the list is read. */
		newProjects?: Omit<NonNullable<Entries["newEntries"]>, "confirm">;
		/** The project that the removal dialog is open for. */
		endingId?: string;
		ending: NonNullable<Entries["ending"]>["state"];
		addOpen: boolean;
		onAddOpenChange: (open: boolean) => void;
		available: AddProjects["candidates"];
		onInclude: AddProjects["onInclude"];
	};
}

/** One GitLab group of a workspace: its projects, its token and its reviews. */
export function WorkspaceGitLabConnection({
	projects,
	syncStopped,
	...connection
}: WorkspaceGitLabConnectionProps) {
	return (
		<WorkspaceRepositoryConnection
			{...connection}
			reads={
				projects && (
					<>
						<WorkspaceConnectionEntries
							noun={PROJECT}
							tool="GitLab"
							state={projects.state}
							entries={projects.entries}
							syncStopped={syncStopped}
							newEntries={projects.newProjects && { ...projects.newProjects, confirm: FOLLOW_NEW }}
							add={
								// The solid button of the level goes to what the connection waits for: a new
								// token, or the answer on comments.
								<Button variant="outline" size="sm" onClick={() => projects.onAddOpenChange(true)}>
									<PlusIcon data-icon="inline-start" />
									Add projects
								</Button>
							}
							pendingId={projects.pendingId}
							onPause={projects.onPause}
							onResume={projects.onResume}
							onAct={projects.onAct}
							ending={
								projects.endingId === undefined
									? undefined
									: { nativeId: projects.endingId, state: projects.ending }
							}
							onEndingChange={projects.onEndingChange}
							onEnd={projects.onEnd}
						/>
						<AddProjectsDialog
							candidates={projects.available}
							open={projects.addOpen}
							onOpenChange={projects.onAddOpenChange}
							onInclude={projects.onInclude}
						/>
					</>
				)
			}
		/>
	);
}
