import type { AuthEventView } from "@/api/types.gen";
import {
	ELEVATION_DESCRIPTION,
	ElevationBadge,
} from "@/areas/operations/admin/audit/ElevationBadge";
import { prettyJson } from "@/areas/operations/admin/audit/pretty-json";
import { refLabel, workspaceLabel } from "@/areas/operations/admin/audit/ref-label";
import { formatTimestamp } from "@/areas/operations/admin/audit/time-format";
import { Badge } from "@/components/ui/badge";
import { CodeBlock, CodeBlockActions, CodeBlockContent } from "@/components/ui/code-block";
import { CopyButton } from "@/components/ui/copy-button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import {
	Sheet,
	SheetBody,
	SheetContent,
	SheetDescription,
	SheetHeader,
	SheetTitle,
} from "@/components/ui/sheet";
import { hasText } from "@/lib/text";

import { eventLabel, resultLabel } from "./audit-format";

interface AdminAuditEventDetailSheetProps {
	event: AuthEventView | null;
	open: boolean;
	onOpenChange: (open: boolean) => void;
	resolveWorkspaceName?: (id: number) => string | undefined;
}

export function AdminAuditEventDetailSheet({
	event,
	open,
	onOpenChange,
	resolveWorkspaceName,
}: AdminAuditEventDetailSheetProps) {
	const ts = event ? formatTimestamp(event.occurredAt) : null;
	const account = event ? refLabel(event.account, event.accountId) : null;
	const actor = event ? refLabel(event.actor, event.actingAccountId) : null;
	const pretty = event ? prettyJson(event.details) : null;
	const workspaceName =
		event?.workspaceId == null ? undefined : resolveWorkspaceName?.(event.workspaceId);

	return (
		<Sheet open={open} onOpenChange={onOpenChange}>
			<SheetContent side="right" initialFocus="content" className="max-w-lg">
				<SheetHeader>
					<SheetTitle>{event ? eventLabel(event.eventType) : "Audit event"}</SheetTitle>
					<SheetDescription>
						{event ? `Event #${event.id} · ${event.eventType}` : ""}
					</SheetDescription>
				</SheetHeader>
				<SheetBody aria-label="Event details">
					{event && (
						<DescriptionList>
							<DescriptionListRow label="Time">
								{ts ? (
									<>
										<span>{ts.local}</span>
										<span className="ml-2 text-xs text-muted-foreground">({ts.isoUtc})</span>
									</>
								) : (
									"—"
								)}
							</DescriptionListRow>
							<DescriptionListRow label="Result">
								<Badge variant={event.result === "FAILURE" ? "destructive" : "outline"}>
									{resultLabel(event.result)}
								</Badge>
							</DescriptionListRow>
							{hasText(event.failureReason) && (
								<DescriptionListRow label="Failure reason">
									<span className="text-destructive">{event.failureReason}</span>
								</DescriptionListRow>
							)}
							<DescriptionListRow label="Account">
								{hasText(account) ? (
									<span>
										{account}
										{hasText(event.account?.email) && account !== event.account.email && (
											<span className="ml-1 text-xs text-muted-foreground">
												{event.account.email}
											</span>
										)}
									</span>
								) : (
									"—"
								)}
							</DescriptionListRow>
							{event.elevatedViaInstanceAdmin && (
								<DescriptionListRow label="Access">
									<ElevationBadge elevated />
									<span className="ml-2 text-xs text-muted-foreground">
										{ELEVATION_DESCRIPTION}
									</span>
								</DescriptionListRow>
							)}
							<DescriptionListRow label="Acting account">{actor ?? "—"}</DescriptionListRow>
							{event.viewedAccountId != null && (
								<DescriptionListRow label="Viewed account">
									#{event.viewedAccountId}
								</DescriptionListRow>
							)}
							<DescriptionListRow label="Workspace">
								{event.workspaceId == null ? "—" : workspaceLabel(event.workspaceId, workspaceName)}
							</DescriptionListRow>
							<DescriptionListRow label="IP address">
								<span className="font-mono text-xs">{event.ipAddress ?? "—"}</span>
							</DescriptionListRow>
							<DescriptionListRow label="User agent">
								<span className="text-xs">{event.userAgent ?? "—"}</span>
							</DescriptionListRow>
							<DescriptionListRow label="Raw data">
								{hasText(pretty) ? (
									<CodeBlock size="sm">
										<CodeBlockActions>
											<CopyButton value={pretty} aria-label="Copy raw data" />
										</CodeBlockActions>
										<CodeBlockContent className="max-h-48">{pretty}</CodeBlockContent>
									</CodeBlock>
								) : (
									"—"
								)}
							</DescriptionListRow>
						</DescriptionList>
					)}
				</SheetBody>
			</SheetContent>
		</Sheet>
	);
}
