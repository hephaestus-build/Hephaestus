import { FingerprintIcon } from "lucide-react";
import { LoadingRegion } from "@/components/ui/loading-region";

import type { PasskeySectionProps } from "@/areas/accounts/settings/PasskeySection";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertAction, AlertDescription, AlertRegion } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";

export type InlinePasskeyPromptProps = Pick<
	PasskeySectionProps,
	"state" | "pendingAction" | "supported" | "operationError" | "onRegister" | "onVerify"
>;

/** The confirmation for one protected part of a page. */
export function InlinePasskeyPrompt({
	state,
	pendingAction,
	supported,
	operationError,
	onRegister,
	onVerify,
}: InlinePasskeyPromptProps) {
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Checking passkeys…">
				<Skeleton className="h-14 w-full" />
			</LoadingRegion>
		);
	}
	if (state.status === "error") {
		return <QueryErrorAlert {...state} title="We could not load your passkeys" />;
	}
	const hasPasskey = state.passkeys.credentials.length > 0;
	const action = hasPasskey ? "Confirm with passkey" : "Add passkey";
	return (
		<div className="space-y-2">
			<Alert>
				<FingerprintIcon aria-hidden />
				<AlertDescription>
					{supported
						? "Confirm with your passkey to see the admin tools."
						: "Open Hephaestus in a browser that can use passkeys."}
				</AlertDescription>
				{supported && (
					<AlertAction>
						<Button
							variant="outline"
							size="sm"
							pending={pendingAction !== undefined}
							onClick={hasPasskey ? onVerify : () => onRegister("")}
						>
							{pendingAction === undefined ? action : "Waiting for your passkey…"}
						</Button>
					</AlertAction>
				)}
			</Alert>
			<AlertRegion priority="assertive">
				{operationError !== undefined && (
					<p className="text-sm text-destructive">{operationError}</p>
				)}
			</AlertRegion>
		</div>
	);
}
