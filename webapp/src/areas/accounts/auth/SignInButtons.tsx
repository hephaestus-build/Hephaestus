import { useRef } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";

import type { IdentityProviderView } from "@/api/types.gen";
import { DevSignInForm } from "@/areas/accounts/auth/DevSignInForm";
import { SignInProviderButton } from "@/components/patterns/access/SignInProviderButton";
import { Alert, AlertTitle, AlertDescription, AlertAction } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { loginProvider, signInChoice } from "@/integrations/login";
import { isSignInProvider } from "@/lib/sign-in-providers";

export type SignInOptions =
	| { status: "loading" }
	| { status: "error"; onRetry: () => void; pending: boolean }
	| { status: "ready"; providers: IdentityProviderView[] };

export interface SignInButtonsProps {
	options: SignInOptions;
	onSignIn: (registrationId: string) => void;
	/** Rejects when the server refuses the session; the form shows the message. */
	onDevSignIn: (username: string) => Promise<void>;
}

/** Lists providers that can start a session. Link-only providers stay in Settings. */
export function SignInButtons({ options, onSignIn, onDevSignIn }: SignInButtonsProps) {
	const buttons = useRef<HTMLDivElement>(null);
	// A dialog that opens before the providers arrive gives its focus to the placeholder.
	const passFocusOn = useFocusOnLeave(
		() => buttons.current?.querySelector<HTMLElement>("button") ?? null,
	);
	if (options.status === "error") {
		return (
			<Alert variant="destructive">
				<AlertTitle>We could not load the sign-in options</AlertTitle>
				<AlertAction>
					<Button variant="outline" pending={options.pending} onClick={options.onRetry}>
						{options.pending ? "Retrying…" : "Retry"}
					</Button>
				</AlertAction>
			</Alert>
		);
	}
	if (options.status === "loading") {
		// Keep the focus target outside the hidden placeholders.
		return (
			<div
				data-sign-in-loading=""
				ref={passFocusOn}
				tabIndex={-1}
				className="focus-visible:outline-hidden"
			>
				<LoadingRegion label="Loading sign-in options…">
					<div className="flex flex-col gap-2">
						<Skeleton className="h-10 w-full" />
						<Skeleton className="h-10 w-full" />
					</div>
				</LoadingRegion>
			</div>
		);
	}
	const { providers } = options;
	const oauthProviders = providers.filter(isSignInProvider);
	const hasDevSignIn = providers.some((provider) => provider.use === "DEV_SIGN_IN");
	if (oauthProviders.length === 0 && !hasDevSignIn) {
		return (
			<Alert>
				<AlertTitle>No sign-in options available</AlertTitle>
				<AlertDescription>
					Ask whoever shared this address how to sign in, or look for the server operator under
					Imprint.
				</AlertDescription>
			</Alert>
		);
	}
	// A signed-out sign-in through single sign-on creates a new account, and accounts are never joined by
	// email, so a person who already has one connects it from Settings instead.
	const singleSignOn = oauthProviders.filter(
		(provider) => loginProvider(provider.providerType).issuer,
	);
	const otherWayIn = oauthProviders.length > singleSignOn.length;
	return (
		<div ref={buttons} className="flex flex-col gap-2">
			{oauthProviders.map((provider, index) => (
				<SignInProviderButton
					key={provider.registrationId}
					provider={signInChoice(provider)}
					takesFocus={index === 0}
					onSignIn={onSignIn}
				/>
			))}
			{hasDevSignIn && <DevSignInForm onSignIn={onDevSignIn} />}
			{singleSignOn.length > 0 && otherWayIn && (
				<p className="text-sm text-muted-foreground">
					Already use Hephaestus? Sign in as before, then connect{" "}
					{singleSignOn
						.map((provider) => provider.displayName ?? provider.registrationId)
						.join(" or ")}{" "}
					in Settings.
				</p>
			)}
		</div>
	);
}
