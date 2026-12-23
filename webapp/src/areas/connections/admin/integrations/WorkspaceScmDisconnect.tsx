import { useState } from "react";

import type { DisconnectEffects } from "@/api/types.gen";
import type { DisconnectTarget } from "@/areas/connections/lib/disconnect-target";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { Button } from "@/components/ui/button";
import { Card, CardDescription, CardFooter, CardHeader } from "@/components/ui/card";

import { type DisconnectTool, TOOL_WORDS } from "./disconnect-words";
import { DisconnectDialog } from "./DisconnectDialog";
import { WorkspaceIntegrationCardHeading } from "./WorkspaceIntegrationCardHeading";
import { SCM_CONNECTION_HEADING_ID } from "./WorkspaceScmTokenSettings";

type ScmTool = Extract<DisconnectTool, "GITHUB_APP" | "GITHUB_TOKEN" | "GITLAB">;

const INSTEAD: Readonly<Record<ScmTool, string>> = {
	GITHUB_APP:
		"To change which repositories Hephaestus can read, change the app installation on GitHub instead.",
	GITHUB_TOKEN: "To use a new token instead, replace the token above.",
	GITLAB: "To use a new token instead, replace the token above.",
};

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
	const { name } = TOOL_WORDS[tool];
	// Once the tool is disconnected, this card leaves with its button.
	const keepFocusOnPage = useFocusOnLeave(SCM_CONNECTION_HEADING_ID);

	return (
		<Card>
			<CardHeader>
				<WorkspaceIntegrationCardHeading>Disconnect {name}</WorkspaceIntegrationCardHeading>
				<CardDescription>
					Stop syncing this workspace with {name} and erase the work that Hephaestus synced from it.
					The workspace and its members stay. {INSTEAD[tool]}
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
