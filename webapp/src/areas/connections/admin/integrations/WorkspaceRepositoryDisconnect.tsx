import { useState } from "react";

import type { DisconnectEffects } from "@/api/types.gen";
import type { DisconnectTarget } from "@/areas/connections/lib/disconnect-target";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";

import { disconnectSettings, type ScmDisconnectTool } from "@/areas/connections/lib/settings";
import { DisconnectDialog } from "./DisconnectDialog";
import { SCM_CONNECTION_HEADING_ID } from "./WorkspaceRepositoryTokenSettings";

interface WorkspaceRepositoryDisconnectProps {
	/** What the workspace is connected with, which decides what a disconnect leaves to do. */
	tool: ScmDisconnectTool;
	target: DisconnectTarget;
	disconnectEffects: DisconnectEffects | undefined;
	/** The caller reports the outcome. The confirmation closes before it is known. */
	onDisconnect: (target: DisconnectTarget) => void;
	pending: boolean;
}

export function WorkspaceRepositoryDisconnect({
	tool,
	target,
	disconnectEffects,
	onDisconnect,
	pending,
}: WorkspaceRepositoryDisconnectProps) {
	const [confirming, setConfirming] = useState<DisconnectTarget | null>(null);
	const { name, alternative } = disconnectSettings(tool);
	// Once the tool is disconnected, this section leaves with its button.
	const keepFocusOnPage = useFocusOnLeave(SCM_CONNECTION_HEADING_ID);

	return (
		<Section
			level={3}
			title={`Disconnect ${name}`}
			description={
				<>
					Stop syncing this {name} connection and erase the work that Hephaestus synced through it.
					The workspace, its members and other connections stay. {alternative}
				</>
			}
		>
			<Button
				ref={keepFocusOnPage}
				variant="destructive-outline"
				onClick={() => setConfirming(target)}
				pending={pending}
			>
				{pending ? "Disconnecting…" : `Disconnect ${name}…`}
			</Button>

			<DisconnectDialog
				target={confirming}
				tool={tool}
				effects={disconnectEffects}
				onConfirm={onDisconnect}
				onClose={() => setConfirming(null)}
			/>
		</Section>
	);
}
