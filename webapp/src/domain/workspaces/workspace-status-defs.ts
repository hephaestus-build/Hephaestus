import { CheckIcon, LockIcon, UnplugIcon, XIcon } from "lucide-react";

import type { AdminWorkspaceView } from "@/api/types.gen";
import type { StatusDef, StatusDefs } from "@/components/patterns/status/status-def";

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

/** A suspended workspace whose app is gone. Nobody can resume it, so it shows its own status. */
export const CLOSED_WORKSPACE_DEF: StatusDef = {
	label: "Closed",
	icon: UnplugIcon,
	badgeVariant: "destructive",
	description:
		"The app that connected its code was uninstalled, so nobody can resume the workspace here.",
};
