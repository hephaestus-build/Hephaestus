import { KeyRoundIcon } from "lucide-react";

import { Button } from "@/components/ui/button";

export interface PasskeySignInButtonProps {
	pending: boolean;
	onSignIn: () => void;
	inHeader?: boolean;
}

/**
 * The button that signs a person in with a passkey.
 *
 * **Use it** on the login page, and with `inHeader` in the public header.
 * **Not for** another way to sign in: use `SignInProviderButton`. Not for adding a passkey to an account: that is in Settings.
 *
 * While `pending`, the label reads "Signing in…" and the button ignores a second press. In the header on
 * a phone it reads "Passkey" and keeps its full name for a screen reader.
 */
export function PasskeySignInButton({
	pending,
	onSignIn,
	inHeader = false,
}: PasskeySignInButtonProps) {
	const label = pending ? "Signing in…" : "Sign in with a passkey";
	return (
		<Button
			variant={inHeader ? "ghost" : "outline"}
			size={inHeader ? "default" : "lg"}
			pending={pending}
			onClick={onSignIn}
			aria-label={inHeader ? label : undefined}
		>
			<KeyRoundIcon aria-hidden="true" />
			{inHeader ? (
				<>
					<span className="max-sm:hidden">{label}</span>
					<span className="sm:hidden">Passkey</span>
				</>
			) : (
				label
			)}
		</Button>
	);
}
