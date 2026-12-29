import { KeyRoundIcon } from "lucide-react";
import { useRef } from "react";

import type { IdentityProviderView } from "@/api/types.gen";
import { DevSignInForm } from "@/areas/accounts/auth/DevSignInForm";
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
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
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

/** Lists providers that can start a session. Link-only providers stay in Settings. */
export function SignInButtons({ options, passkey, onSignIn, onDevSignIn }: SignInButtonsProps) {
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
		// `aria-label` on a plain container is a prohibited attribute; the name has to be real text.
		return (
			<div
				ref={passFocusOn}
				tabIndex={-1}
				className="flex flex-col gap-2 focus-visible:outline-hidden"
				aria-busy="true"
			>
				<span className="sr-only">Loading sign-in options…</span>
				<Skeleton className="h-10 w-full" />
				<Skeleton className="h-10 w-full" />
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
		(provider) => provider.providerType?.toUpperCase() === "OIDC",
	);
	const otherWayIn = oauthProviders.length > singleSignOn.length;
	return (
		<div ref={buttons} className="flex flex-col gap-2">
			{oauthProviders.map((provider, index) => (
				<SignInProviderButton
					key={provider.registrationId}
					provider={provider}
					takesFocus={index === 0}
					onSignIn={onSignIn}
				/>
			))}
			{oauthProviders.length > 0 &&
				(passkey.status === "unsupported" ? (
					<p className="text-center text-sm text-muted-foreground">
						This browser doesn’t support passkeys.
					</p>
				) : (
					<>
						<Button
							variant="outline"
							size="lg"
							pending={passkey.status === "pending"}
							onClick={passkey.onSignIn}
						>
							<KeyRoundIcon aria-hidden="true" />
							{passkey.status === "pending" ? "Signing in…" : "Sign in with a passkey"}
						</Button>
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
									<AlertDescription>Check your connection and try again.</AlertDescription>
								</Alert>
							)}
						</AlertRegion>
					</>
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
