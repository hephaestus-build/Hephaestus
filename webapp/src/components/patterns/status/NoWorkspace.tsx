import { Link } from "@tanstack/react-router";
import { Folders, PlusIcon } from "lucide-react";
import type { ReactNode } from "react";

import { EmptyState } from "@/components/patterns/status/EmptyState";
import { buttonVariants } from "@/components/ui/button";

/** Whether the reader may create a workspace on this instance, or only an instance admin may. */
export type WorkspaceCreation = "allowed" | "instance-admin-only";

export interface NoWorkspaceProps {
	/** Level 1 where this is the whole page; 2 where it sits under something else, such as the sidebar. */
	headingLevel?: 1 | 2;
	/** Undefined while the creation policy is unread: the page then offers no step it may take back. */
	creation: WorkspaceCreation | undefined;
	secondaryAction?: ReactNode;
}

const NOT_A_MEMBER = "You are not a member of any workspace yet.";

export function NoWorkspace({ headingLevel = 1, creation, secondaryAction }: NoWorkspaceProps) {
	return (
		<EmptyState
			variant="plain"
			icon={<Folders />}
			title="No workspace"
			headingLevel={headingLevel}
			description={
				creation === "instance-admin-only"
					? `${NOT_A_MEMBER} Members come from GitHub or GitLab: ask whoever manages your organization or group to add you, or ask an instance admin to create a workspace.`
					: NOT_A_MEMBER
			}
			action={
				creation === "allowed" || secondaryAction !== undefined ? (
					<div className="flex flex-wrap items-center justify-center gap-3">
						{creation === "allowed" && (
							<Link to="/workspaces/new" className={buttonVariants()}>
								<PlusIcon className="mr-2 size-4" />
								Create workspace
							</Link>
						)}
						{secondaryAction}
					</div>
				) : undefined
			}
		/>
	);
}
