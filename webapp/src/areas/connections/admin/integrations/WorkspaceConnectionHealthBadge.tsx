import type { VariantProps } from "class-variance-authority";

import { Badge, type badgeVariants } from "@/components/ui/badge";

import { type ConnectionHealth, connectionHealthLabel } from "./sync-format";

type BadgeVariant = NonNullable<VariantProps<typeof badgeVariants>["variant"]>;

const HEALTH_VARIANT: Record<ConnectionHealth, BadgeVariant> = {
	HEALTHY: "secondary",
	DEGRADED: "warning",
	FAILED: "destructive",
	DISCONNECTED: "outline",
};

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
	const verified = health !== "HEALTHY" || synced;
	const variant: BadgeVariant =
		health === "SYNCING" || !verified ? "secondary" : HEALTH_VARIANT[health];
	const label = health === "SYNCING" ? "Syncing" : connectionHealthLabel(health, synced);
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
