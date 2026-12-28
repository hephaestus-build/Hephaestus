import type { ConfigAuditEntryView } from "@/api/types.gen";
import {
	ELEVATION_DESCRIPTION,
	ElevationBadge,
} from "@/areas/operations/admin/audit/ElevationBadge";
import { prettyJson } from "@/areas/operations/admin/audit/pretty-json";
import { workspaceLabel } from "@/areas/operations/admin/audit/ref-label";
import { formatTimestamp } from "@/areas/operations/admin/audit/time-format";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	CodeBlock,
	CodeBlockActions,
	CodeBlockContent,
	CodeBlockHeader,
	CodeBlockTitle,
} from "@/components/ui/code-block";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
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

import {
	ACTION_BADGE,
	type Action,
	actionLabel,
	actorDisplay,
	entityTypeLabel,
	fieldLabel,
	fieldChanges,
	subjectLabel,
} from "./config-audit-format";

const VALUES_HEADING: Record<Action, string> = {
	CREATED: "Initial values",
	UPDATED: "Changes",
	DELETED: "Final values",
};

export interface ConfigAuditDetailSheetProps {
	entry: ConfigAuditEntryView | null;
	open: boolean;
	onOpenChange: (open: boolean) => void;
	shareAddress?: (id: number) => string;
	resolveWorkspaceName?: (id: number) => string | undefined;
}

export function ConfigAuditDetailSheet({
	entry,
	open,
	onOpenChange,
	shareAddress,
	resolveWorkspaceName,
}: ConfigAuditDetailSheetProps) {
	const ts = entry ? formatTimestamp(entry.occurredAt) : null;
	const changes = entry ? fieldChanges(entry) : [];
	const actor = entry ? actorDisplay(entry) : null;
	const subject = entry ? subjectLabel(entry) : null;
	const workspaceName =
		entry?.workspaceId == null ? undefined : resolveWorkspaceName?.(entry.workspaceId);
	const oldRaw = prettyJson(entry?.oldValue);
	const newRaw = prettyJson(entry?.newValue);
	const valuesHeading = VALUES_HEADING[entry?.action ?? "UPDATED"];

	return (
		<Sheet open={open} onOpenChange={onOpenChange}>
			<SheetContent side="right" initialFocus="content" className="max-w-lg">
				<SheetHeader>
					<SheetTitle>{entry ? subject?.label : "Settings change"}</SheetTitle>
					<SheetDescription>
						{entry ? `${actionLabel(entry.action)} · ${entityTypeLabel(entry.entityType)}` : ""}
					</SheetDescription>
					{entry?.id !== undefined && shareAddress && (
						<CopyButton value={shareAddress(entry.id)} aria-label="Copy audit entry link" />
					)}
				</SheetHeader>
				<SheetBody aria-label="Change details">
					{entry && actor && (
						<div className="space-y-4">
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
								<DescriptionListRow label="Action">
									<Badge variant={ACTION_BADGE[entry.action ?? "UPDATED"]}>
										{actionLabel(entry.action)}
									</Badge>
								</DescriptionListRow>
								<DescriptionListRow label="Setting">
									<span>{entityTypeLabel(entry.entityType)}</span>
									{hasText(entry.entityId) && (
										<span className="ml-2 font-mono text-xs text-muted-foreground">
											{entry.entityId}
										</span>
									)}
								</DescriptionListRow>
								<DescriptionListRow label="Actor">
									{actor.kind === "SYSTEM" ? (
										<span className="text-muted-foreground">System</span>
									) : (
										<span>
											{actor.primary}
											{hasText(actor.primaryEmail) && actor.primaryEmail !== actor.primary && (
												<span className="ml-1 text-xs text-muted-foreground">
													{actor.primaryEmail}
												</span>
											)}
										</span>
									)}
								</DescriptionListRow>
								{entry.elevatedViaInstanceAdmin && (
									<DescriptionListRow label="Access">
										<ElevationBadge elevated />
										<span className="ml-2 text-xs text-muted-foreground">
											{ELEVATION_DESCRIPTION}
										</span>
									</DescriptionListRow>
								)}
								{hasText(actor.actingAs) && (
									<DescriptionListRow label="Impersonating">{actor.actingAs}</DescriptionListRow>
								)}
								<DescriptionListRow label="Workspace">
									{entry.workspaceId == null
										? "Instance-wide"
										: workspaceLabel(entry.workspaceId, workspaceName)}
								</DescriptionListRow>
							</DescriptionList>

							<div>
								<h3 className="mb-2 text-sm font-medium">{valuesHeading}</h3>
								{changes.length === 0 ? (
									<p className="text-sm text-muted-foreground">No field changes recorded</p>
								) : (
									<dl className="divide-y rounded-md border">
										{changes.map((change) => (
											<div key={fieldLabel(change.path)} className="grid gap-1 p-3 text-sm">
												<dt className="font-medium wrap-anywhere" title={fieldLabel(change.path)}>
													{fieldLabel(change.path)}
												</dt>
												<dd className="grid grid-cols-2 gap-3 wrap-anywhere tabular-nums">
													{entry.action !== "CREATED" && (
														<span>
															<span className="block text-xs text-muted-foreground">Before</span>
															{change.before ?? "—"}
														</span>
													)}
													{entry.action !== "DELETED" && (
														<span>
															<span className="block text-xs text-muted-foreground">After</span>
															{change.after ?? "—"}
														</span>
													)}
												</dd>
											</div>
										))}
									</dl>
								)}
							</div>

							{(hasText(oldRaw) || hasText(newRaw)) && (
								<Collapsible key={entry.id}>
									<CollapsibleTrigger render={<Button type="button" variant="quiet" size="sm" />}>
										Show raw snapshots
									</CollapsibleTrigger>
									<CollapsibleContent className="mt-2 space-y-2">
										{hasText(oldRaw) && <RawSnapshot title="Before" raw={oldRaw} />}
										{hasText(newRaw) && <RawSnapshot title="After" raw={newRaw} />}
									</CollapsibleContent>
								</Collapsible>
							)}
						</div>
					)}
				</SheetBody>
			</SheetContent>
		</Sheet>
	);
}

/** One stored snapshot, as JSON, under the side of the change it was taken on. */
function RawSnapshot({ title, raw }: { title: "Before" | "After"; raw: string }) {
	return (
		<CodeBlock size="sm">
			<CodeBlockHeader>
				<CodeBlockTitle>{title}</CodeBlockTitle>
				<CodeBlockActions>
					<CopyButton value={raw} aria-label={`Copy ${title.toLowerCase()} snapshot`} />
				</CodeBlockActions>
			</CodeBlockHeader>
			<CodeBlockContent className="max-h-48">{raw}</CodeBlockContent>
		</CodeBlock>
	);
}
