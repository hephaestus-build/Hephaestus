import { useState } from "react";

import type { DisconnectEffects } from "@/api/types.gen";
import type { DisconnectTarget } from "@/areas/connections/lib/disconnect-target";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { Button } from "@/components/ui/button";
import { Card, CardDescription, CardFooter, CardHeader } from "@/components/ui/card";

import { DisconnectDialog } from "./DisconnectDialog";
import { WorkspaceIntegrationCardHeading } from "./WorkspaceIntegrationCardHeading";
import { SCM_TOKEN_HEADING_ID } from "./WorkspaceScmTokenSettings";

interface WorkspaceGitLabDisconnectProps {
	target: DisconnectTarget;
	disconnectEffects: DisconnectEffects | undefined;
	/** The caller reports the outcome. The confirmation closes before it is known. */
	onDisconnect: (target: DisconnectTarget) => void;
	isDisconnecting: boolean;
}

export function WorkspaceGitLabDisconnect({
	target,
	disconnectEffects,
	onDisconnect,
	isDisconnecting,
}: WorkspaceGitLabDisconnectProps) {
	const [confirming, setConfirming] = useState<DisconnectTarget | null>(null);
	// Once GitLab is disconnected, this card leaves with its button.
	const keepFocusOnPage = useFocusOnLeave(SCM_TOKEN_HEADING_ID);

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
					ref={keepFocusOnPage}
					variant="destructive-outline"
					onClick={() => setConfirming(target)}
					pending={isDisconnecting}
				>
					{isDisconnecting ? "Disconnecting…" : "Disconnect GitLab…"}
				</Button>
			</CardFooter>

			<DisconnectDialog
				target={confirming}
				tool="GITLAB"
				effects={disconnectEffects}
				onConfirm={onDisconnect}
				onClose={() => setConfirming(null)}
			/>
		</Card>
	);
}
