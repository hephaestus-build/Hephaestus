import { useState } from "react";
import type { PanelState } from "@/lib/panel-state";

import { Alert, AlertTitle, AlertAction } from "@/components/ui/alert";
import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { SETTINGS } from "@/domain/navigation/settings-pages";

import {
	SettingsEmpty,
	SettingsGroup,
	SettingsRow,
} from "@/modules/platform/navigation/shared/SettingsGroup";

export interface LeavableWorkspace {
	slug: string;
	name: string;
}

export interface LeaveWorkspaceSectionProps {
	state: PanelState<{ workspaces: LeavableWorkspace[] }>;
	/** The workspace whose leave is under way. */
	leavingSlug?: string;
	/** Why the last leave failed, in the server's words. */
	leaveError?: string;
	/** Leaves the workspace. Resolves on success; rejects to keep the confirmation open. */
	onLeave: (slug: string) => Promise<void>;
	/** Clears the last failure when the confirmation closes. */
	onDismissError: () => void;
}

/** The workspaces the reader belongs to, each with a way to leave it. */
export function LeaveWorkspaceSection({
	state,
	leavingSlug,
	leaveError,
	onLeave,
	onDismissError,
}: LeaveWorkspaceSectionProps) {
	const [confirming, setConfirming] = useState<LeavableWorkspace>();
	const leaving = confirming !== undefined && leavingSlug === confirming.slug;

	return (
		<>
			<SettingsGroup
				id="workspaces"
				title={SETTINGS.workspaces.label}
				aria-busy={state.status === "loading"}
				list={state.status === "ready" && state.workspaces.length > 0}
				notice={
					state.status === "error" && (
						<Alert variant="destructive">
							<AlertTitle>We could not load your workspaces.</AlertTitle>
							<AlertAction>
								<Button variant="outline" size="sm" pending={state.pending} onClick={state.onRetry}>
									{state.pending ? "Retrying…" : "Retry"}
								</Button>
							</AlertAction>
						</Alert>
					)
				}
			>
				{state.status === "loading" && (
					<SettingsRow label={<Skeleton className="h-4 w-32" />}>
						<Skeleton className="h-8 w-16" />
					</SettingsRow>
				)}
				{state.status === "ready" && state.workspaces.length === 0 && (
					<SettingsEmpty>You are not a member of a workspace.</SettingsEmpty>
				)}
				{state.status === "ready" &&
					state.workspaces.map((workspace) => (
						<SettingsRow key={workspace.slug} role="listitem" label={workspace.name}>
							<Button
								variant="outline"
								size="sm"
								aria-label={`Leave ${workspace.name}`}
								data-agent-confirm={`Removes you from ${workspace.name} after you confirm.`}
								disabled={leavingSlug === workspace.slug}
								onClick={() => setConfirming(workspace)}
							>
								Leave
							</Button>
						</SettingsRow>
					))}
			</SettingsGroup>
			<AlertDialog
				open={confirming !== undefined}
				onOpenChange={(open) => {
					// A leave under way finishes in this confirmation, whose outcome it then shows.
					if (!open && !leaving) {
						setConfirming(undefined);
						onDismissError();
					}
				}}
			>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Leave {confirming?.name}?</AlertDialogTitle>
						<AlertDialogDescription>
							You lose access to the workspace and stop getting its practice feedback. Your history
							there stays recorded. To come back, ask a workspace admin. Syncing with GitHub or
							GitLab will not add you back.
						</AlertDialogDescription>
					</AlertDialogHeader>
					{leaveError !== undefined && (
						<Alert variant="destructive">
							<AlertTitle>{leaveError}</AlertTitle>
						</Alert>
					)}
					<AlertDialogFooter>
						<AlertDialogCancel disabled={leaving}>Cancel</AlertDialogCancel>
						<AlertDialogAction
							variant="destructive"
							pending={leaving}
							onClick={() => {
								if (confirming === undefined) {
									return;
								}
								onLeave(confirming.slug)
									.then(() => setConfirming(undefined))
									// The failure shows in the open confirmation, so the reader can read it or try again.
									.catch(() => undefined);
							}}
						>
							{leaving ? "Leaving…" : "Leave workspace"}
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
		</>
	);
}
