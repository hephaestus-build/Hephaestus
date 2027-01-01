import type { AuthEventView } from "@/api/types.gen";
import { AuditAccount } from "@/areas/operations/admin/audit/AuditAccount";
import { ElevationBadge } from "@/areas/operations/admin/audit/ElevationBadge";
import { refLabel } from "@/areas/operations/admin/audit/ref-label";
import { Badge } from "@/components/ui/badge";
import { TableCell } from "@/components/ui/table";
import { hasText } from "@/lib/text";

import { AdminAuditEventDetailSheet } from "./AdminAuditEventDetailSheet";
import {
	eventLabel,
	eventSeverity,
	resultLabel,
	severityDotClass,
	severityScreenReaderPrefix,
} from "./audit-format";
import type { AuditListState } from "./audit-list";
import { AuditTable } from "./AuditTable";

export interface AdminAuditTableProps {
	state: AuditListState<AuthEventView>;
	/** Pass when a filter applies. The empty result offers to clear it. */
	onResetFilters?: () => void;
	onFilterAccount?: (id: number) => void;
	onFilterActor?: (id: number) => void;
	resolveWorkspaceName?: (id: number) => string | undefined;
}

export function AdminAuditTable({
	state,
	onResetFilters,
	onFilterAccount,
	onFilterActor,
	resolveWorkspaceName,
}: AdminAuditTableProps) {
	return (
		<AuditTable
			state={state}
			log="events"
			onResetFilters={onResetFilters}
			columns={{ Event: "w-28", Result: "w-16", Account: "w-24" }}
			renderDetails={(event, sheet) => (
				<AdminAuditEventDetailSheet
					event={event}
					{...sheet}
					resolveWorkspaceName={resolveWorkspaceName}
				/>
			)}
			renderEntry={(event) => {
				const label = eventLabel(event.eventType, event.result);
				const severity = eventSeverity(event.eventType, event.result);
				const screenReaderPrefix = severityScreenReaderPrefix(severity);
				const { accountId, actingAccountId } = event;
				const account = refLabel(event.account, accountId);
				const actor = refLabel(event.actor, actingAccountId);
				return {
					label: `${label}${hasText(account) ? `, ${account}` : ""}`,
					cells: (
						<>
							<TableCell>
								<span className="flex items-center gap-2" title={event.eventType}>
									<span
										className={`size-1.5 shrink-0 rounded-full ${severityDotClass(severity)}`}
										aria-hidden
									/>
									{hasText(screenReaderPrefix) && (
										<span className="sr-only">{screenReaderPrefix}</span>
									)}
									<span className="text-sm">{label}</span>
									<ElevationBadge elevated={event.elevatedViaInstanceAdmin} />
								</span>
							</TableCell>
							<TableCell>
								<Badge variant={event.result === "FAILURE" ? "destructive" : "outline"}>
									{resultLabel(event.result)}
								</Badge>
							</TableCell>
							<TableCell className="max-w-[12rem]">
								<span className="flex">
									{hasText(account) ? (
										<AuditAccount
											label={account}
											email={event.account?.email}
											accountId={accountId}
											filterBy="account"
											onFilter={onFilterAccount}
										/>
									) : (
										"—"
									)}
								</span>
								{hasText(actor) && (
									<span className="flex gap-1 text-xs text-muted-foreground">
										by
										<AuditAccount
											label={actor}
											email={event.actor?.email}
											accountId={actingAccountId}
											filterBy="actor"
											onFilter={onFilterActor}
										/>
									</span>
								)}
							</TableCell>
						</>
					),
				};
			}}
		/>
	);
}
