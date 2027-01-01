import { useRef } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";

import type { IdentityProviderView } from "@/api/types.gen";
import { DevSignInForm } from "@/areas/accounts/signin/DevSignInForm";
import { PasskeySignInButton } from "@/components/patterns/access/PasskeySignInButton";
import { SignInProviderButton } from "@/components/patterns/access/SignInProviderButton";
import {
	Alert,
	AlertTitle,
	AlertDescription,
	AlertAction,
	AlertRegion,
} from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { loginProvider, signInChoice } from "@/domain/integrations/login";
import { isSignInProvider } from "@/lib/sign-in-providers";

export type SignInOptions =
	| { status: "loading" }
	| { status: "error"; onRetry: () => void; pending: boolean }
	| { status: "ready"; providers: IdentityProviderView[] };

export interface SignInButtonsProps {
	options: SignInOptions;
	passkey:
		| { status: "unsupported" }
		| { status: "ready" | "pending" | "refused" | "unavailable"; onSignIn: () => void };
	onSignIn: (registrationId: string) => void;
	/** Rejects when the server refuses the session; the form shows the message. */
	onDevSignIn: (username: string) => Promise<void>;
}

/** Offers a passkey even when the provider list is unavailable. Link-only providers stay in Settings. */
export function SignInButtons({ options, passkey, onSignIn, onDevSignIn }: SignInButtonsProps) {
	const buttons = useRef<HTMLDivElement>(null);
	// A dialog that opens before the providers arrive gives its focus to the placeholder.
	const passFocusOn = useFocusOnLeave(
		() => buttons.current?.querySelector<HTMLElement>("button") ?? null,
	);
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
	const providers = options.status === "ready" ? options.providers : [];
	const oauthProviders = providers.filter(isSignInProvider);
	const hasDevSignIn = providers.some((provider) => provider.use === "DEV_SIGN_IN");
	// A signed-out sign-in through single sign-on creates a new account, and accounts are never joined by
	// email, so a person who already has one connects it from Settings instead.
	const singleSignOn = oauthProviders.filter(
		(provider) => loginProvider(provider.providerType).issuer,
	);
	const otherWayIn = oauthProviders.length > singleSignOn.length;
	return (
		<div ref={buttons} className="flex flex-col gap-2">
			{options.status === "error" && (
				<Alert variant="destructive">
					<AlertTitle>Couldn’t load sign-in providers</AlertTitle>
					<AlertAction>
						<Button variant="outline" pending={options.pending} onClick={options.onRetry}>
							{options.pending ? "Retrying…" : "Retry"}
						</Button>
					</AlertAction>
				</Alert>
			)}
			{options.status === "ready" && oauthProviders.length === 0 && !hasDevSignIn && (
				<Alert>
					<AlertTitle>No sign-in providers available</AlertTitle>
					<AlertDescription>
						Ask whoever shared this address how to sign in, or look for the server operator under
						Imprint.
					</AlertDescription>
				</Alert>
			)}
			{oauthProviders.map((provider, index) => (
				<SignInProviderButton
					key={provider.registrationId}
					provider={signInChoice(provider)}
					takesFocus={index === 0}
					onSignIn={onSignIn}
				/>
			))}
			{passkey.status === "unsupported" ? (
				<p className="text-center text-sm text-muted-foreground">
					This browser doesn’t support passkeys.
				</p>
			) : (
				<>
					<PasskeySignInButton pending={passkey.status === "pending"} onSignIn={passkey.onSignIn} />
					<AlertRegion priority="assertive">
						{passkey.status === "refused" && (
							<Alert variant="destructive">
								<AlertTitle>Couldn’t sign in with a passkey</AlertTitle>
								<AlertDescription>Try again or use a connected account.</AlertDescription>
							</Alert>
						)}
						{passkey.status === "unavailable" && (
							<Alert variant="destructive">
								<AlertTitle>Couldn’t reach Hephaestus</AlertTitle>
								<AlertDescription>Check your connection, then reload the page.</AlertDescription>
							</Alert>
						)}
					</AlertRegion>
				</>
			)}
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
