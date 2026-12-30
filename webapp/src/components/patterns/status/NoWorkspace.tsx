import { Link } from "@tanstack/react-router";
import { Folders, PlusIcon } from "lucide-react";

import { EmptyState } from "@/components/patterns/status/EmptyState";
import { buttonVariants } from "@/components/ui/button";
import { memberships } from "@/runtime/tool-navigation";

/** Whether the reader may create a workspace on this instance, or only an instance admin may. */
export type WorkspaceCreation = "allowed" | "instance-admin-only";

export interface NoWorkspaceProps {
	/** Undefined while the creation policy is unread: the page then offers no step it may take back. */
	creation: WorkspaceCreation | undefined;
}

const NOT_A_MEMBER = "You are not a member of any workspace yet.";

export function NoWorkspace({ creation }: NoWorkspaceProps) {
	return (
		<EmptyState
			variant="plain"
			icon={<Folders />}
			title="No workspace"
			headingLevel={1}
			description={
				creation === "instance-admin-only"
					? `${NOT_A_MEMBER} Ask the person who manages your ${memberships} to add you. An instance admin can also create a workspace for you.`
					: NOT_A_MEMBER
			}
			action={
				creation === "allowed" ? (
					<Link to="/workspaces/new" className={buttonVariants()}>
						<PlusIcon className="mr-2 size-4" />
						Create workspace
					</Link>
				) : undefined
			}
		/>
	);
}
