import { type ReactElement, useState } from "react";
import { fn, screen } from "storybook/test";

import { ConfirmAccessDialog } from "@/areas/accounts/auth/ConfirmAccessDialog";
import { identityProviders } from "@/mocks/fixtures/auth";
import { expectSettledVisible } from "@/stories/overlay";

/** Stand in for a server that asks for confirmation on submit. Closing shows the form again. */
export function CredentialChallenge({ children }: { children: (ask: () => void) => ReactElement }) {
	const [open, setOpen] = useState(false);
	return open ? (
		<ConfirmAccessDialog
			open
			onOpenChange={setOpen}
			providers={identityProviders}
			onSignIn={fn()}
			loading={false}
			error={false}
			retrying={false}
			onRetry={fn()}
			maxAgeSeconds={300}
		/>
	) : (
		children(() => setOpen(true))
	);
}

export async function expectCredentialChallenge() {
	await expectSettledVisible(await screen.findByRole("dialog", { name: "Confirm access" }));
}
