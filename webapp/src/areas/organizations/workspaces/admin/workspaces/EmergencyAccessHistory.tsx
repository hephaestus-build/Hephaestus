import { useId } from "react";
import type { EmergencyGrant } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardHeader, CardContent, CardTitle } from "@/components/ui/card";
import { Field, FieldLabel } from "@/components/ui/field";
import {
	Select,
	SelectTrigger,
	SelectValue,
	SelectContent,
	requireSelection,
} from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDateTime } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";

interface EmergencyAccessHistoryProps {
	teams: { id: number; displayName: string; workspaceSlug: string }[];
	selected?: number;
	onSelect: (id: number) => void;
	history: PanelState<{ grants: EmergencyGrant[] }>;
}

export function EmergencyAccessHistory({
	teams,
	selected,
	onSelect,
	history,
}: EmergencyAccessHistoryProps) {
	const label = useId();
	return (
		<Card data-agent-hidden>
			<CardHeader>
				<CardTitle render={<h2>Emergency access</h2>} />
			</CardHeader>
			<CardContent className="grid gap-4">
				<Field>
					<FieldLabel id={label}>Workspace</FieldLabel>
					<Select
						items={teams.map((team) => ({
							label: `${team.displayName} · ${team.workspaceSlug}`,
							value: team.id,
						}))}
						value={selected ?? null}
						onValueChange={requireSelection((id: number) => onSelect(id))}
					>
						<SelectTrigger aria-labelledby={label}>
							<SelectValue placeholder="Choose a workspace" />
						</SelectTrigger>
						<SelectContent aria-labelledby={label} />
					</Select>
				</Field>
				{selected !== undefined && history.status === "loading" && <Skeleton className="h-16" />}
				{selected !== undefined && history.status === "error" && (
					<QueryErrorAlert title="We could not load emergency access" {...history} />
				)}
				{selected !== undefined &&
					history.status === "ready" &&
					(history.grants.length === 0 ? (
						<p className="text-sm">No emergency access to this workspace.</p>
					) : (
						<ul className="divide-y">
							{history.grants.map((grant) => (
								<li key={grant.id} className="grid gap-1 py-3 text-sm">
									<p className="font-medium">{grant.actorName ?? "Deleted account"}</p>
									{grant.reason !== undefined && <p className="wrap-anywhere">{grant.reason}</p>}
									<p className="text-muted-foreground">
										Started {formatDateTime(grant.startedAt)} ·{" "}
										{grant.endedAt
											? `Ended ${formatDateTime(grant.endedAt)}`
											: `Until ${formatDateTime(grant.expiresAt)}`}
									</p>
								</li>
							))}
						</ul>
					))}
			</CardContent>
		</Card>
	);
}
