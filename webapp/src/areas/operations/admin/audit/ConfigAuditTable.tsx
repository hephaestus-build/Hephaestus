import { cn } from "cn";
import { Bot, UserCog } from "lucide-react";

import type { ConfigAuditEntryView } from "@/api/types.gen";
import { AuditAccount } from "@/areas/operations/admin/audit/AuditAccount";
import { ElevationBadge } from "@/areas/operations/admin/audit/ElevationBadge";

import { TableCell } from "@/components/ui/table";
import { hasText } from "@/lib/text";

import type { AuditListState } from "./audit-list";
import { AuditTable } from "./AuditTable";
import {
	fieldLabel,
	fieldChanges,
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
				Change: "w-48",
				...(showWorkspace && { Workspace: "w-24" }),
				Field: "w-32",
				Before: "w-24",
				After: "w-24",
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
				const changes = fieldChanges(entry);
				const shown = changes.slice(0, 3);
				const workspaceName =
					entry.workspaceId == null ? undefined : resolveWorkspaceName?.(entry.workspaceId);
				return {
					label: `${subject.label}, ${actionLabel(entry.action).toLowerCase()}`,
					cells: (
						<>
							<TableCell className="max-w-xs whitespace-normal @max-3xl/audit:col-span-full @max-3xl/audit:max-w-none">
								<span className="flex flex-wrap items-center gap-x-1.5">
									<ActorCell actor={actor} onFilterActor={onFilterActor} />
									<span className="wrap-anywhere" title={subject.hint}>
										{changeSummary(entry)}
									</span>
									<ElevationBadge elevated={entry.elevatedViaInstanceAdmin} />
								</span>
								{changes.length > shown.length && (
									<span className="text-xs text-muted-foreground">
										{changes.length - shown.length} more{" "}
										{changes.length - shown.length === 1 ? "field" : "fields"}
									</span>
								)}
							</TableCell>
							{showWorkspace && (
								<TableCell className="max-w-[10rem] truncate text-sm text-muted-foreground @max-3xl/audit:col-span-full">
									{entry.workspaceId == null
										? "Instance-wide"
										: (workspaceName ?? `#${entry.workspaceId}`)}
								</TableCell>
							)}
							{(["path", "before", "after"] as const).map((side) => (
								<TableCell
									key={side}
									className={cn(
										"max-w-48 min-w-0 tabular-nums",
										shown.length === 0 && "@max-3xl/audit:hidden",
									)}
								>
									<span
										aria-hidden
										className="hidden text-xs text-muted-foreground @max-3xl/audit:block"
									>
										{{ path: "Field", before: "Before", after: "After" }[side]}
									</span>
									{shown.length === 0
										? "—"
										: shown.map((change) => {
												const value =
													side === "path" ? fieldLabel(change.path) : (change[side] ?? "—");
												return (
													<span
														key={change.path}
														className={cn(
															"block",
															side !== "after" && "text-muted-foreground",
															shown.length === 1 ? "wrap-anywhere whitespace-normal" : "truncate",
														)}
														title={side === "path" ? change.path : value}
													>
														{value}
													</span>
												);
											})}
								</TableCell>
							))}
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
