import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { type ReactElement, useState } from "react";
import { screen, within } from "storybook/test";

import { installSession } from "@/app/access/install-session";
import { currentUser, identityProviders } from "@/mocks/fixtures/auth";
import CredentialConfirmationContainer from "@/modules/accounts/signin/CredentialConfirmationContainer";
import { keepSignInOptions } from "@/modules/accounts/signin/sign-in-options-cache";
import { AuthProvider } from "@/runtime/auth/AuthContext";
import { sessionRequests } from "@/runtime/auth/session-requests";
import { expectSettledVisible } from "@/stories/overlay";

installSession();

/** The account and the sign-in options that the page has read, so the dialog asks no server. */
function signedInClient() {
	const client = new QueryClient({
		defaultOptions: { queries: { retry: false, staleTime: Number.POSITIVE_INFINITY } },
	});
	client.setQueryData(sessionRequests().identityKey(), currentUser);
	keepSignInOptions(client, identityProviders);
	return client;
}

/** Puts the dialog of the page in place of the form when the form saves, as the routes do. */
export function CredentialChallenge({
	returnFocusId,
	children,
}: {
	returnFocusId: string;
	children: (ask: () => void) => ReactElement;
}) {
	const [client] = useState(signedInClient);
	const [asked, setAsked] = useState(false);
	return (
		<QueryClientProvider client={client}>
			<AuthProvider>
				{asked ? (
					<CredentialConfirmationContainer
						maxAgeSeconds={300}
						returnFocusId={returnFocusId}
						onDismiss={() => setAsked(false)}
					/>
				) : (
					children(() => setAsked(true))
				)}
			</AuthProvider>
		</QueryClientProvider>
	);
}

/** Both linked accounts of the fixture can confirm, so the dialog has read who is signed in. */
export async function expectCredentialChallenge() {
	const dialog = await screen.findByRole("dialog", { name: "Confirm access" });
	await expectSettledVisible(dialog);
	for (const provider of ["GitHub", "GitLab"]) {
		await expectSettledVisible(
			within(dialog).getByRole("button", { name: `Continue with ${provider}` }),
		);
	}
}
