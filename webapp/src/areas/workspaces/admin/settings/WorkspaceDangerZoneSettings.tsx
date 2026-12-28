import { Link } from "@tanstack/react-router";
import { type ReactNode, useState } from "react";
import { SettingGroup, SettingRow } from "@/components/patterns/forms/SettingGroup";

import { AlertRegion } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";

import {
	ConfirmAccessDialog,
	type ConfirmAccessDialogProps,
} from "@/components/patterns/access/ConfirmAccessDialog";

import { DeleteWorkspaceAlertDialog } from "./DeleteWorkspaceAlertDialog";

/** Whether the reader owns the workspace, which deletion needs. */
export type OwnerCheck =
	| { status: "pending" }
	| { status: "failed"; retrying: boolean; onRetry: () => void }
	| { status: "known"; owner: boolean };

export interface WorkspaceDangerZoneSettingsProps {
	workspaceSlug: string;
	suspend?: ReactNode;
	ownerCheck: OwnerCheck;
	deleting: boolean;
	/** Deletes the workspace. Resolves on success; rejects to keep the confirmation open. */
	onDelete: () => Promise<void>;
	/** Shown when the server asks for a recent sign-in before it deletes the workspace. */
	confirmation: ConfirmAccessDialogProps;
}

export function WorkspaceDangerZoneSettings({
	workspaceSlug,
	suspend,
	ownerCheck,
	deleting,
	onDelete,
	confirmation,
}: WorkspaceDangerZoneSettingsProps) {
	const [dialogOpen, setDialogOpen] = useState(false);
	const isOwner = ownerCheck.status === "known" && ownerCheck.owner;

	return (
		<SettingGroup title="Suspend or delete">
			{suspend}
			<SettingRow
				label={<h3>Delete workspace</h3>}
				description={
					<>
						<p>
							Permanently delete content, settings, memberships and stored credentials. Audit and
							accounting records remain.
						</p>
						<p>
							The{" "}
							<InlineLink render={<Link to="/settings" />} tone="prose">
								personal export in Your settings
							</InlineLink>{" "}
							covers your account. You cannot export the workspace.
						</p>
						<AlertRegion>
							{ownerCheck.status === "pending" && (
								<p className="text-sm text-muted-foreground">Checking your permissions…</p>
							)}
						</AlertRegion>
						{ownerCheck.status === "failed" && (
							<p className="text-sm text-destructive" role="alert">
								We could not verify that you are the workspace owner.
							</p>
						)}
						{ownerCheck.status === "known" && !ownerCheck.owner && (
							<p className="text-sm text-muted-foreground">
								Only the workspace owner can delete this workspace.
							</p>
						)}
					</>
				}
			>
				{isOwner && (
					<Button
						variant="destructive-outline"
						data-agent-hidden
						onClick={() => setDialogOpen(true)}
					>
						Delete workspace
					</Button>
				)}
				{ownerCheck.status === "failed" && (
					<Button pending={ownerCheck.retrying} variant="outline" onClick={ownerCheck.onRetry}>
						{ownerCheck.retrying ? "Retrying…" : "Retry"}
					</Button>
				)}
			</SettingRow>
			<DeleteWorkspaceAlertDialog
				key={workspaceSlug}
				// The sign-in request replaces the confirmation while it is open.
				open={dialogOpen && !confirmation.open}
				onOpenChange={setDialogOpen}
				workspaceSlug={workspaceSlug}
				deletion={
					deleting
						? { status: "pending" }
						: {
								status: "ready",
								onConfirm: () => {
									onDelete()
										.then(() => setDialogOpen(false))
										// The failure has its own notice, and the open confirmation lets the owner try again.
										.catch(() => undefined);
								},
							}
				}
			/>
			<ConfirmAccessDialog {...confirmation} />
		</SettingGroup>
	);
}
