import { useState } from "react";

import type { DisconnectEffects } from "@/api/types.gen";
import type { DisconnectTarget } from "@/areas/connections/lib/disconnect-target";
import { Button } from "@/components/ui/button";
import { Card, CardDescription, CardFooter, CardHeader, CardTitle } from "@/components/ui/card";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";

import { DISCONNECT_WORDS, type DisconnectTool } from "@/areas/connections/lib/settings";
import { DisconnectDialog } from "./DisconnectDialog";
import { SCM_CONNECTION_HEADING_ID } from "./WorkspaceScmTokenSettings";

type ScmTool = Extract<DisconnectTool, "GITHUB_APP" | "GITHUB_TOKEN" | "GITLAB">;

interface WorkspaceScmDisconnectProps {
	/** What the workspace is connected with, which decides what a disconnect leaves to do. */
	tool: ScmTool;
	target: DisconnectTarget;
	disconnectEffects: DisconnectEffects | undefined;
	/** The caller reports the outcome. The confirmation closes before it is known. */
	onDisconnect: (target: DisconnectTarget) => void;
	pending: boolean;
}

export function WorkspaceScmDisconnect({
	tool,
	target,
	disconnectEffects,
	onDisconnect,
	pending,
}: WorkspaceScmDisconnectProps) {
	const [confirming, setConfirming] = useState<DisconnectTarget | null>(null);
	const { name, alternative } = DISCONNECT_WORDS[tool];
	// Once the tool is disconnected, this card leaves with its button.
	const keepFocusOnPage = useFocusOnLeave(SCM_CONNECTION_HEADING_ID);

	return (
		<Card>
			<CardHeader>
				<CardTitle render={<h2>Disconnect {name}</h2>} />
				<CardDescription>
					Stop syncing this {name} connection and erase the work that Hephaestus synced through it.
					The workspace, its members and other connections stay. {alternative}
				</CardDescription>
			</CardHeader>
			<CardFooter className="justify-end">
				<Button
					ref={keepFocusOnPage}
					variant="destructive-outline"
					onClick={() => setConfirming(target)}
					pending={pending}
				>
					{pending ? "Disconnecting…" : `Disconnect ${name}…`}
				</Button>
			</CardFooter>

			<DisconnectDialog
				target={confirming}
				tool={tool}
				effects={disconnectEffects}
				onConfirm={onDisconnect}
				onClose={() => setConfirming(null)}
			/>
		</Card>
	);
}
