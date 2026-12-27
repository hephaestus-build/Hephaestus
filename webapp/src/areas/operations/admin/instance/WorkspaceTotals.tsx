import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import { Building2, Users } from "lucide-react";
import { StatTile, StatTileSkeleton } from "@/components/patterns/metrics/StatTile";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { FOCUS_RING } from "@/components/ui/focus";
import type { PanelState } from "@/lib/panel-state";

interface WorkspaceTotalsProps {
	state: PanelState<{ workspaces: readonly { status: string; memberCount?: number | null }[] }>;
}

/** Both totals come from one read. A missing count means the instance withheld it. */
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
	const { workspaces } = state;
	const active = workspaces.filter((ws) => ws.status === "ACTIVE").length;
	const known = workspaces.flatMap((ws) => ws.memberCount ?? []);
	const memberships = known.reduce((sum, n) => sum + n, 0);
	const partial = known.length !== workspaces.length;
	let total: number | string = memberships;
	if (partial) {
		total = memberships === 0 ? "Withheld" : `At least ${memberships}`;
	}
	return (
		<Link to="/admin/workspaces" className={cn(grid, "rounded-xl", FOCUS_RING)}>
			<StatTile
				variant="interactive"
				title="Workspaces"
				icon={<Building2 className="size-4 text-muted-foreground" aria-hidden />}
				value={workspaces.length}
				detail={
					<p className="text-sm text-muted-foreground">
						{workspaces.length === 0 ? "None created yet" : `${active} active`}
					</p>
				}
			/>
			<StatTile
				variant="interactive"
				title="Workspace memberships"
				icon={<Users className="size-4 text-muted-foreground" aria-hidden />}
				value={total}
				detail={
					<p className="text-sm text-muted-foreground">
						{partial
							? "Counts for workspaces with 1 to 4 members are hidden"
							: "Counts a person once per workspace"}
					</p>
				}
			/>
		</Link>
	);
}
