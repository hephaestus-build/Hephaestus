import { KeyRoundIcon } from "lucide-react";

import { Button } from "@/components/ui/button";

export interface PasskeySignInButtonProps {
	pending: boolean;
	onSignIn: () => void;
	inHeader?: boolean;
}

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
