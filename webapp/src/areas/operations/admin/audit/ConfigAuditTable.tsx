import { Bot, UserCog } from "lucide-react";

import type { ConfigAuditEntryView } from "@/api/types.gen";
import { AuditAccount } from "@/areas/operations/admin/audit/AuditAccount";
import { ElevationBadge } from "@/areas/operations/admin/audit/ElevationBadge";
import { Badge } from "@/components/ui/badge";
import { TableCell } from "@/components/ui/table";
import { hasText } from "@/lib/text";

import type { AuditListState } from "./audit-list";
import { AuditTable } from "./AuditTable";
import {
	ACTION_BADGE,
	actionLabel,
	actorDisplay,
	changeSummary,
	subjectLabel,
} from "./config-audit-format";
import { ConfigAuditDetailSheet } from "./ConfigAuditDetailSheet";

export interface ConfigAuditTableProps {
	state: AuditListState<ConfigAuditEntryView>;
	/** Pass when a filter applies. The empty result offers to clear it. */
	onResetFilters?: () => void;
	onFilterActor?: (id: number) => void;
	showWorkspace?: boolean;
	shareAddress?: (id: number) => string;
	resolveWorkspaceName?: (id: number) => string | undefined;
}

export function ConfigAuditTable({
	state,
	onResetFilters,
	showWorkspace = false,
	onFilterActor,
	shareAddress,
	resolveWorkspaceName,
}: ConfigAuditTableProps) {
	return (
		<AuditTable
			state={state}
			log="changes"
			onResetFilters={onResetFilters}
			columns={{
				Action: "w-16",
				Setting: "w-32",
				...(showWorkspace && { Workspace: "w-24" }),
				Actor: "w-24",
			}}
			renderDetails={(entry, sheet) => (
				<ConfigAuditDetailSheet
					entry={entry}
					{...sheet}
					shareAddress={shareAddress}
					resolveWorkspaceName={resolveWorkspaceName}
				/>
			)}
			renderEntry={(entry) => {
				const actor = actorDisplay(entry);
				const subject = subjectLabel(entry);
				const summary = changeSummary(entry);
				const workspaceName =
					entry.workspaceId == null ? undefined : resolveWorkspaceName?.(entry.workspaceId);
				return {
					label: `${subject.label}, ${actionLabel(entry.action).toLowerCase()}`,
					cells: (
						<>
							<TableCell>
								<Badge variant={ACTION_BADGE[entry.action ?? "UPDATED"]}>
									{actionLabel(entry.action)}
								</Badge>
							</TableCell>
							<TableCell className="max-w-[14rem] truncate" title={subject.hint ?? subject.label}>
								{subject.label}
							</TableCell>
							{showWorkspace && (
								<TableCell className="max-w-[10rem] truncate text-sm text-muted-foreground">
									{entry.workspaceId == null
										? "Instance-wide"
										: (workspaceName ?? `#${entry.workspaceId}`)}
								</TableCell>
							)}
							<TableCell className="max-w-[14rem]">
								<span className="flex min-w-0 items-center gap-1.5">
									<ActorCell actor={actor} onFilterActor={onFilterActor} />
									<ElevationBadge elevated={entry.elevatedViaInstanceAdmin} />
								</span>
								<span className="block truncate text-xs text-muted-foreground" title={summary}>
									{summary}
								</span>
							</TableCell>
						</>
					),
				};
			}}
		/>
	);
}

function ActorCell({
	actor,
	onFilterActor,
}: {
	actor: ReturnType<typeof actorDisplay>;
	onFilterActor?: (id: number) => void;
}) {
	if (actor.kind === "SYSTEM") {
		return (
			<span className="flex items-center gap-1.5 text-muted-foreground">
				<Bot className="size-3.5 shrink-0" aria-hidden />
				System
			</span>
		);
	}
	return (
		<span className="flex min-w-0 items-center gap-1.5">
			{actor.kind === "IMPERSONATED" && <UserCog className="size-3.5 shrink-0" aria-hidden />}
			<AuditAccount
				label={actor.primary}
				email={actor.primaryEmail}
				accountId={actor.filterId}
				filterBy="actor"
				onFilter={onFilterActor}
			/>
			{hasText(actor.actingAs) && (
				<span className="truncate text-xs text-muted-foreground">acting as {actor.actingAs}</span>
			)}
		</span>
	);
}
