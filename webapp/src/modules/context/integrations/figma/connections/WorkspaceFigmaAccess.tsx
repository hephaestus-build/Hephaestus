import { ExternalLinkIcon } from "lucide-react";
import { useRef } from "react";

import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";

import { WorkspaceIntegrationErasing } from "@/modules/context/connections/WorkspaceIntegrationErasing";
import { WorkspaceIntegrationNotEnabled } from "@/modules/context/connections/WorkspaceIntegrationNotEnabled";

const FIGMA_ACCESS_ID = "figma-access";
/** Takes the focus when a disconnect removes the control that started it. */
export const FIGMA_HEADING_ID = `${FIGMA_ACCESS_ID}-title`;

export type WorkspaceFigmaAccessProps =
	/** This instance has not enabled Figma, so the section offers no connect action. */
	| { state: "not-enabled" }
	/** The data of an ended connection is due and still here, so nothing can connect yet. */
	| { state: "erasing" }
	/** The server offers no action that this build knows, so the section only says what the account is for. */
	| { state: "no-action" }
	| {
			state: "disconnected";
			/** Starts the sign-in at Figma. The page leaves for Figma when it succeeds. */
			onConnect: () => void;
			pending: boolean;
	  }
	| {
			state: "connected";
			/** The connection waits for a new sign-in, so the reconnect is the main step. */
			mustReconnect?: boolean;
			/**
			 * Starts the sign-in at Figma again, which replaces the stored access and keeps the connection
			 * and its files. The page leaves for Figma when it succeeds.
			 */
			onReconnect: () => void;
			reconnectPending: boolean;
			/** A disconnect runs, so a reconnect cannot start. */
			disconnectPending: boolean;
	  };

function ToFigma({ pending, children }: { pending: boolean; children: string }) {
	return pending ? (
		"Redirecting to Figma…"
	) : (
		<>
			{children}
			<ExternalLinkIcon className="size-3.5" />
		</>
	);
}

/**
 * The Figma account of a workspace: the step that connects it, or the way to sign in again with the
 * same account. `WorkspaceConnectionDisconnect` holds the way out.
 */
export function WorkspaceFigmaAccess(props: WorkspaceFigmaAccessProps) {
	const heading = useRef<HTMLHeadingElement>(null);
	if (props.state === "connected") {
		return (
			<Section
				id={FIGMA_ACCESS_ID}
				level={3}
				headingRef={heading}
				title="Figma account"
				description="Hephaestus reads the files as the account that connected Figma. To renew its access, reconnect with the same account. The files stay included."
			>
				<Button
					variant={props.mustReconnect === true ? "default" : "outline"}
					pending={props.reconnectPending}
					disabled={props.disconnectPending}
					onClick={props.onReconnect}
				>
					<ToFigma pending={props.reconnectPending}>Reconnect Figma</ToFigma>
				</Button>
			</Section>
		);
	}
	return (
		<Section
			id={FIGMA_ACCESS_ID}
			level={3}
			headingRef={heading}
			// Only a workspace that can connect is told to.
			title={props.state === "disconnected" ? "Connect Figma" : "Figma account"}
			description="Connect an account that can open the designs. After you sign in, you choose the files and who can see them."
		>
			{props.state === "not-enabled" && (
				<WorkspaceIntegrationNotEnabled displayName="Figma" doc="figmaIntegration" />
			)}
			{props.state === "erasing" && <WorkspaceIntegrationErasing />}
			{props.state === "disconnected" && (
				<Button pending={props.pending} onClick={props.onConnect}>
					<ToFigma pending={props.pending}>Connect Figma</ToFigma>
				</Button>
			)}
		</Section>
	);
}
