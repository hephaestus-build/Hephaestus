import type { IdentityProviderView } from "@/api/types.gen";
import type { Glyph } from "@/components/patterns/status/status-def";
import { Button } from "@/components/ui/button";

export type SignInChoice = IdentityProviderView & { mark?: Glyph };

export function SignInProviderButton({
	provider,
	takesFocus = false,
	onSignIn,
}: {
	provider: SignInChoice;
	/** A dialog moves the focus here when it opens, so that Enter continues. */
	takesFocus?: boolean;
	onSignIn: (registrationId: string) => void;
}) {
	const { mark: Mark } = provider;
	const registrationId = provider.registrationId ?? "";
	const label = provider.displayName ?? registrationId;
	return (
		<Button
			variant="outline"
			data-autofocus={takesFocus ? "" : undefined}
			onClick={() => onSignIn(registrationId)}
			className="h-auto min-h-10 w-full whitespace-normal"
		>
			{Mark && <Mark aria-hidden className="shrink-0" />}
			<span className="min-w-0 wrap-anywhere">Continue with {label}</span>
		</Button>
	);
}
