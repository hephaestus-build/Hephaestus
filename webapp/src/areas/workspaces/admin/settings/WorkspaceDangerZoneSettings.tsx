import { Link } from "@tanstack/react-router";
import { useState } from "react";
import { Section } from "@/components/patterns/page/Section";

import { AlertRegion } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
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
	ownerCheck: OwnerCheck;
	deleting: boolean;
	/** Deletes the workspace. Resolves on success; rejects to keep the confirmation open. */
	onDelete: () => Promise<void>;
	/** Shown when the server asks for a recent sign-in before it deletes the workspace. */
	confirmation: ConfirmAccessDialogProps;
}

export function WorkspaceDangerZoneSettings({
	workspaceSlug,
	ownerCheck,
	deleting,
	onDelete,
	confirmation,
}: WorkspaceDangerZoneSettingsProps) {
	const [dialogOpen, setDialogOpen] = useState(false);
	const isOwner = ownerCheck.status === "known" && ownerCheck.owner;

	return (
		<Section size="lg" title="Danger zone">
			<Card variant="destructive">
				<CardContent>
					<div className="flex flex-col items-start justify-between gap-4 sm:flex-row sm:gap-6">
						<div className="flex-1 space-y-2">
							<h3 className="text-base font-medium">Delete this workspace</h3>
							<p className="text-sm leading-relaxed text-muted-foreground">
								This permanently deletes workspace content, settings, memberships, and locally
								stored credentials. Audit and accounting records remain. You cannot undo this.
							</p>
							<p className="text-sm leading-relaxed text-muted-foreground">
								Hephaestus has no workspace-level export. The{" "}
								<InlineLink render={<Link to="/settings" />} tone="prose">
									personal export in Your settings
								</InlineLink>{" "}
								covers your own account only.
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
						</div>
						{isOwner && (
							<Button
								variant="destructive"
								className="w-full shrink-0 sm:mt-1 sm:w-auto"
								data-agent-hidden
								onClick={() => setDialogOpen(true)}
							>
								Delete workspace
							</Button>
						)}
						{ownerCheck.status === "failed" && (
							<Button
								pending={ownerCheck.retrying}
								variant="outline"
								className="w-full shrink-0 sm:mt-1 sm:w-auto"
								onClick={ownerCheck.onRetry}
							>
								{ownerCheck.retrying ? "Retrying…" : "Retry"}
							</Button>
						)}
					</div>
				</CardContent>
			</Card>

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
		</Section>
	);
}
