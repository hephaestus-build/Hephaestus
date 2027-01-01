import {
	CircleCheckIcon,
	ClockIcon,
	RefreshCwIcon,
	TriangleAlertIcon,
	CircleXIcon,
	UnplugIcon,
} from "lucide-react";
import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import type { ConnectionHealth } from "./sync-format";

const HEALTH = {
	HEALTHY: {
		label: "Healthy",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "A sync has succeeded and the connection reports no problems.",
	},
	DEGRADED: {
		label: "Degraded",
		icon: TriangleAlertIcon,
		badgeVariant: "warning",
		description: "The connection reports a problem.",
	},
	FAILED: {
		label: "Failed",
		icon: CircleXIcon,
		badgeVariant: "destructive",
		description: "The connection failed.",
	},
	DISCONNECTED: {
		label: "Disconnected",
		icon: UnplugIcon,
		badgeVariant: "outline",
		description: "The connection has ended.",
	},
	SYNCING: {
		label: "Syncing",
		icon: RefreshCwIcon,
		badgeVariant: "secondary",
		description: "A sync is in progress.",
	},
	UNSYNCED: {
		label: "Not synced yet",
		icon: ClockIcon,
		badgeVariant: "secondary",
		description: "No sync has succeeded yet.",
	},
} satisfies StatusDefs<ConnectionHealth | "SYNCING" | "UNSYNCED">;

export interface WorkspaceConnectionHealthBadgeProps {
	health: ConnectionHealth | "SYNCING";
	/** Whether a sync of this connection has ever succeeded: "Healthy" needs one. */
	synced: boolean;
	announce?: boolean;
}

export function WorkspaceConnectionHealthBadge({
	health,
	synced,
	announce = true,
}: WorkspaceConnectionHealthBadgeProps) {
	// An active connection can report healthy before its first successful sync.
	const def = definitionFor(HEALTH, health === "HEALTHY" && !synced ? "UNSYNCED" : health);
	return (
		<StatusBadge
			def={def}
			role="status"
			aria-live={announce ? "polite" : "off"}
			aria-label={`Connection health: ${def.label}`}
		/>
	);
}
