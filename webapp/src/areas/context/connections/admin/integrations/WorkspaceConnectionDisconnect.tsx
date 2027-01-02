import { useState } from "react";

import type { DisconnectEffects } from "@/api/types.gen";
import type { DisconnectTarget } from "@/areas/context/connections/lib/disconnect-target";
import {
	type DisconnectedConnection,
	disconnectSettings,
} from "@/areas/context/connections/lib/settings";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";

import { DisconnectDialog } from "./DisconnectDialog";

/** `kind` and `managedAtProvider` say what the workspace is connected with, which decides what a disconnect leaves to do. */
export interface WorkspaceConnectionDisconnectProps extends DisconnectedConnection {
	target: DisconnectTarget;
	disconnectEffects: DisconnectEffects | undefined;
	/** The caller reports the outcome. The confirmation closes before it is known. */
	onDisconnect: (target: DisconnectTarget) => void;
	pending: boolean;
	/** Another change of this connection runs, so a disconnect cannot start. */
	disabled?: boolean;
	/** The heading that takes the focus when the disconnect removes this section. */
	focusAfterId: string;
}

/** The way out of a connection. It is the last section of every connection, and it asks first. */
export function WorkspaceConnectionDisconnect({
	kind,
	managedAtProvider,
	target,
	disconnectEffects,
	onDisconnect,
	pending,
	disabled = false,
	focusAfterId,
}: WorkspaceConnectionDisconnectProps) {
	const [confirming, setConfirming] = useState<DisconnectTarget | null>(null);
	const { name, stops, alternative } = disconnectSettings({ kind, managedAtProvider });
	const keepFocusOnPage = useFocusOnLeave(focusAfterId);

	return (
		<Section
			level={3}
			title={`Disconnect ${name}`}
			description={
				<>
					{stops} It erases what it read through this connection. The workspace, its members and
					other connections stay. {alternative}
				</>
			}
		>
			<Button
				ref={keepFocusOnPage}
				variant="destructive-outline"
				onClick={() => setConfirming(target)}
				pending={pending}
				disabled={disabled}
			>
				{pending ? "Disconnecting…" : `Disconnect ${name}…`}
			</Button>

			<DisconnectDialog
				target={confirming}
				kind={kind}
				managedAtProvider={managedAtProvider}
				effects={disconnectEffects}
				onConfirm={onDisconnect}
				onClose={() => setConfirming(null)}
			/>
		</Section>
	);
}
