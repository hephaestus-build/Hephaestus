import { formatDuration, intervalToDuration } from "date-fns";
import type { ReactNode, Ref } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";

import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogDescription,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";
import { SignInProviderButton, type SignInChoice } from "./SignInProviderButton";

export interface ConfirmAccessDialogProps {
	open: boolean;
	contentRef?: Ref<HTMLDivElement>;
	/** Where focus goes when the dialog is gone, for a caller whose trigger leaves with it. */
	finalFocus?: () => HTMLElement | null;
	onOpenChange: (open: boolean) => void;
	/**
	 * Registrations this account can confirm with — the caller has already intersected what the
	 * instance offers with what the account is linked to. Offering anything else resolves or
	 * provisions a *different* account and signs the operator out of their own session.
	 */
	state: PanelState<{ providers: SignInChoice[] }>;
	/** How recent the sign-in has to be, in whole seconds, when the server named a window. */
	maxAgeSeconds?: number;
	onSignIn: (registrationId: string) => void;
}

function signInWindow(maxAgeSeconds: number): string {
	return formatDuration(intervalToDuration({ start: 0, end: maxAgeSeconds * 1000 }));
}

/**
 * A dialog that asks the person to sign in again before a sensitive action.
 *
 * **Use it** when the server refuses an action because the sign-in is too old. A successful sign-in returns to the page without repeating the action.
 * **Not for** a question about the action itself: use `ConfirmDialog`. Not for the first sign-in: that is the login page.
 *
 * The caller offers only the accounts that this person has connected. Another account would sign the
 * person out of their own session. `state` shows the choices loading, failed or ready. With
 * `maxAgeSeconds`, the dialog says how recent the sign-in has to be.
 */
export function ConfirmAccessDialog({
	open,
	contentRef,
	finalFocus,
	onOpenChange,
	state,
	maxAgeSeconds,
	onSignIn,
}: ConfirmAccessDialogProps) {
	let body: ReactNode;
	if (state.status === "loading") {
		body = (
			<LoadingRegion label="Loading sign-in options…">
				<Skeleton className="h-9 w-full" />
			</LoadingRegion>
		);
	} else if (state.status === "error") {
		body = (
			<>
				<p role="alert">We could not load the sign-in options.</p>
				<Button variant="outline" pending={state.pending} onClick={state.onRetry}>
					{state.pending ? "Retrying…" : "Retry"}
				</Button>
			</>
		);
	} else if (state.providers.length === 0) {
		body = <p>None of your connected accounts can confirm access. Contact your instance admin.</p>;
	} else {
		body = state.providers.map((provider) => (
			<SignInProviderButton
				key={provider.registrationId ?? provider.displayName}
				provider={provider}
				onSignIn={onSignIn}
			/>
		));
	}

	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			<DialogContent ref={contentRef} finalFocus={finalFocus}>
				<DialogHeader>
					<DialogTitle>Confirm access</DialogTitle>
					{state.status === "ready" && state.providers.length > 0 && (
						<DialogDescription>
							{maxAgeSeconds === undefined
								? "Sign in again, then retry your action."
								: `Sign in again, then retry your action within ${signInWindow(maxAgeSeconds)}.`}
						</DialogDescription>
					)}
				</DialogHeader>
				<DialogBody className="flex flex-col gap-2">{body}</DialogBody>
			</DialogContent>
		</Dialog>
	);
}
