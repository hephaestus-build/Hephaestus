import type { VariantProps } from "class-variance-authority";

import { Badge, type badgeVariants } from "@/components/ui/badge";

import { type ConnectionHealth, connectionHealthLabel } from "./sync-format";

type BadgeVariant = NonNullable<VariantProps<typeof badgeVariants>["variant"]>;

const HEALTH_VARIANT: Record<ConnectionHealth, BadgeVariant> = {
	PENDING: "secondary",
	HEALTHY: "success",
	DEGRADED: "warning",
	FAILED: "destructive",
	DISCONNECTED: "outline",
};

export interface WorkspaceConnectionHealthBadgeProps {
	health: ConnectionHealth;
	/** Whether a sync of this connection has ever succeeded: "Healthy" needs one. */
	synced: boolean;
	/** A running job supersedes a stale last-failed health so the badge reads "Syncing", not "Failed". */
	isSyncing?: boolean;
	announce?: boolean;
}

export function WorkspaceConnectionHealthBadge({
	health,
	synced,
	isSyncing = false,
	announce = true,
}: WorkspaceConnectionHealthBadgeProps) {
	const verified = health !== "HEALTHY" || synced;
	const variant: BadgeVariant = isSyncing || !verified ? "secondary" : HEALTH_VARIANT[health];
	const label = isSyncing ? "Syncing" : connectionHealthLabel(health, synced);
	return (
		<Badge
			variant={variant}
			role="status"
			aria-live={announce ? "polite" : "off"}
			aria-label={`Connection health: ${label}`}
		>
			{label}
		</Badge>
	);
}
