import { useState } from "react";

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
import { Card, CardDescription, CardFooter, CardHeader } from "@/components/ui/card";

import type { DisconnectTarget } from "@/areas/connections/lib/disconnect-target";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { WorkspaceIntegrationCardHeading } from "./WorkspaceIntegrationCardHeading";
import { SCM_TOKEN_HEADING_ID } from "./WorkspaceScmTokenSettings";

interface WorkspaceGitLabDisconnectProps {
	target: DisconnectTarget;
	/** Rejects when the disconnect fails; the caller says why. */
	onDisconnect: (target: DisconnectTarget) => Promise<void>;
	isDisconnecting: boolean;
}

export function WorkspaceGitLabDisconnect({
	target,
	onDisconnect,
	isDisconnecting,
}: WorkspaceGitLabDisconnectProps) {
	const [confirming, setConfirming] = useState<DisconnectTarget>();
	const keepFocusOnPage = useFocusOnLeave(SCM_TOKEN_HEADING_ID);

	const confirm = async () => {
		if (!confirming) {
			return;
		}
		try {
			await onDisconnect(confirming);
			setConfirming(undefined);
		} catch {
			// The dialog stays open to try again; the caller has already said why it failed.
		}
	};

	return (
		<Card>
			<CardHeader>
				<WorkspaceIntegrationCardHeading>Disconnect GitLab</WorkspaceIntegrationCardHeading>
				<CardDescription>
					Stop syncing this workspace with GitLab and erase the work that Hephaestus synced from it.
					The workspace and its members stay. To use a new token instead, replace the token above.
				</CardDescription>
			</CardHeader>
			<CardFooter className="justify-end">
				<Button
					variant="destructive-outline"
					onClick={() => setConfirming(target)}
					pending={isDisconnecting}
				>
					{isDisconnecting ? "Disconnecting…" : "Disconnect GitLab…"}
				</Button>
			</CardFooter>

			<AlertDialog
				open={confirming !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setConfirming(undefined);
					}
				}}
			>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Disconnect GitLab?</AlertDialogTitle>
						<AlertDialogDescription>
							This removes the GitLab connection for this workspace and asks GitLab to remove the
							webhooks that Hephaestus set up. If GitLab does not confirm, this page shows it. It
							also erases the repository mirror, the work synced from it, and the teams and activity
							read from GitLab. The practice results and feedback that came from that work are
							erased too. You cannot undo this. Projects in GitLab stay, and so does feedback that
							Hephaestus already posted on merge requests. To use GitLab later, reconnect it with a
							token. Hephaestus then syncs the work again. Revoke the old token in GitLab yourself.
						</AlertDialogDescription>
					</AlertDialogHeader>
					<AlertDialogFooter>
						<AlertDialogCancel disabled={isDisconnecting}>Cancel</AlertDialogCancel>
						{/* Once GitLab is disconnected, this card and its dialog leave with the action. */}
						<AlertDialogAction
							ref={keepFocusOnPage}
							variant="destructive"
							pending={isDisconnecting}
							onClick={() => {
								void confirm();
							}}
						>
							{isDisconnecting ? "Disconnecting…" : "Disconnect GitLab"}
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
		</Card>
	);
}
