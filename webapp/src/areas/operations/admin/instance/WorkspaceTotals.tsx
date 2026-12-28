import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import { Building2, Users } from "lucide-react";
import { StatTile, StatTileSkeleton } from "@/components/patterns/metrics/StatTile";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { FOCUS_RING } from "@/components/ui/focus";
import type { PanelState } from "@/lib/panel-state";

interface WorkspaceTotalsProps {
	state: PanelState<{
		workspaceCount: number;
		activeWorkspaces: number;
		visibleMemberships: number;
	}>;
}

export function WorkspaceTotals({ state }: WorkspaceTotalsProps) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="We could not load workspace totals"
				error={state.error}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const grid = "grid gap-4 sm:grid-cols-2";
	if (state.status === "loading") {
		return (
			<div className={grid} aria-busy>
				<StatTileSkeleton />
				<StatTileSkeleton />
			</div>
		);
	}
	const { workspaceCount, activeWorkspaces: active, visibleMemberships: memberships } = state;
	return (
		<Link to="/admin/workspaces" className={cn(grid, "rounded-xl", FOCUS_RING)}>
			<StatTile
				variant="interactive"
				title="Workspaces"
				icon={<Building2 className="size-4 text-muted-foreground" aria-hidden />}
				value={workspaceCount}
				detail={
					<p className="text-sm text-muted-foreground">
						{workspaceCount === 0 ? "None created yet" : `${active} active`}
					</p>
				}
			/>
			<StatTile
				variant="interactive"
				title="Workspace memberships"
				icon={<Users className="size-4 text-muted-foreground" aria-hidden />}
				value={memberships}
			/>
		</Link>
	);
}
