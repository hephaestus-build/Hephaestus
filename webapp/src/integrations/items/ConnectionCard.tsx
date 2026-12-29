import { CircleHelpIcon, LinkIcon, Link2OffIcon, PlugIcon, TriangleAlertIcon } from "lucide-react";
import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Card, CardHeader, CardContent, CardTitle } from "@/components/ui/card";
import { capitalise } from "@/lib/text";
import { ItemReference } from "./ItemReference";

const states = {
	ACTIVE: {
		label: "Connected",
		icon: LinkIcon,
		badgeVariant: "success",
		description: "The connection is active.",
	},
	DISCONNECTED: {
		label: "Disconnected",
		icon: Link2OffIcon,
		badgeVariant: "secondary",
		description: "The connection ended.",
	},
} satisfies StatusDefs<string>;
const unconfigured = {
	label: "Not connected",
	icon: PlugIcon,
	badgeVariant: "outline",
	description: "There is no connection yet.",
} as const;
const unavailable = {
	label: "Status unavailable",
	icon: CircleHelpIcon,
	badgeVariant: "outline",
	description: "The connection status is unavailable.",
} as const;

/** The catalog owns the state and repair. An active connection alone does not prove a successful read. */
export function ConnectionCard({ connection: entry }: { connection: IntegrationCatalogEntry }) {
	const fallback = entry.connectionId === undefined ? unconfigured : unavailable;
	const status =
		entry.connectionState === undefined ? fallback : definitionFor(states, entry.connectionState);
	return (
		<Card size="sm">
			<CardHeader>
				<div className="flex flex-wrap items-center justify-between gap-2">
					<CardTitle className="min-w-0 flex-1">
						<ItemReference to={entry.reference} level="placed" interactive={false} />
					</CardTitle>
					<StatusBadge def={status} wrap />
				</div>
			</CardHeader>
			{(entry.scope ?? entry.problem) && (
				<CardContent>
					<div className="grid gap-2 text-sm wrap-anywhere">
						{entry.scope && <span>{capitalise(entry.scope.many)}</span>}
						{entry.problem && (
							<p className="flex items-start gap-2">
								<TriangleAlertIcon aria-hidden className="mt-0.5 size-4 shrink-0 text-warning" />
								{entry.problem.repair ?? "Check the connection settings."}
							</p>
						)}
						{entry.problem?.projects?.map((project) => (
							<bdi key={project} className="text-xs text-muted-foreground">
								{project}
							</bdi>
						))}
					</div>
				</CardContent>
			)}
		</Card>
	);
}
