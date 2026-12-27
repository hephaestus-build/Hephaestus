import { formatDuration, intervalToDuration } from "date-fns";
import type { ReactNode, Ref } from "react";

import type { IdentityProviderView } from "@/api/types.gen";
import { SignInProviderButton } from "@/areas/accounts/auth/SignInProviderButton";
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

export interface ConfirmAccessDialogProps {
	open: boolean;
	contentRef?: Ref<HTMLDivElement>;
	onOpenChange: (open: boolean) => void;
	/**
	 * Registrations this account can confirm with — the caller has already intersected what the
	 * instance offers with what the account is linked to. Offering anything else resolves or
	 * provisions a *different* account and signs the operator out of their own session.
	 */
	providers: IdentityProviderView[];
	loading: boolean;
	error: boolean;
	/** How recent the sign-in has to be, in whole seconds, when the server named a window. */
	maxAgeSeconds?: number;
	onSignIn: (registrationId: string) => void;
	onRetry: () => void;
	/** The read of the sign-in options runs again: Retry keeps focus and ignores a press. */
	retrying: boolean;
}

function signInWindow(maxAgeSeconds: number): string {
	return formatDuration(intervalToDuration({ start: 0, end: maxAgeSeconds * 1000 }));
}

export function ConfirmAccessDialog({
	open,
	contentRef,
	onOpenChange,
	providers,
	loading,
	error,
	maxAgeSeconds,
	onSignIn,
	onRetry,
	retrying,
}: ConfirmAccessDialogProps) {
	let body: ReactNode;
	if (loading) {
		body = (
			<>
				<span className="sr-only">Loading sign-in options…</span>
				<Skeleton className="h-9 w-full" />
			</>
		);
	} else if (error) {
		body = (
			<>
				<p role="alert">We could not load the sign-in options.</p>
				<Button variant="outline" pending={retrying} onClick={onRetry}>
					{retrying ? "Retrying…" : "Retry"}
				</Button>
			</>
		);
	} else if (providers.length === 0) {
		body = <p>No supported sign-in provider is available. Contact your instance operator.</p>;
	} else {
		body = providers.map((provider) => (
			<SignInProviderButton
				key={provider.registrationId ?? provider.displayName}
				provider={provider}
				onSignIn={onSignIn}
			/>
		));
	}

	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			<DialogContent ref={contentRef}>
				<DialogHeader>
					<DialogTitle>Confirm access</DialogTitle>
					<DialogDescription>
						{maxAgeSeconds === undefined
							? "This action needs a recent sign-in. "
							: `This action needs a sign-in from the last ${signInWindow(maxAgeSeconds)}. `}
						Sign in again with an identity already connected to your account, then try the action
						again. Your provider may sign you straight back in without asking for anything. That is
						normal. It refreshes your last sign-in time, but it is not a second factor.
					</DialogDescription>
				</DialogHeader>
				<DialogBody className="flex flex-col gap-2" aria-busy={loading}>
					{body}
				</DialogBody>
			</DialogContent>
		</Dialog>
	);
}
