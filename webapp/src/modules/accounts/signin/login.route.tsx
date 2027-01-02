import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { useEffect, useState } from "react";
import { loginProvider } from "@/domain/accounts/login";

import { LoginPage } from "@/modules/accounts/signin/LoginPage";
import { usePasskeySignIn } from "@/modules/accounts/signin/use-passkey-sign-in";
import { useSignInProviders } from "@/modules/accounts/signin/use-sign-in-providers";
import { pageTitle } from "@/modules/platform/navigation/shared/page-title";
import {
	recentAccountDeletionNotice,
	clearAccountDeletedNotice,
} from "@/runtime/auth/account-deleted-notice";
import { useAuth } from "@/runtime/auth/AuthContext";
import { safeReturnTo } from "@/runtime/auth/return-to";

interface LoginSearch {
	returnTo?: string;
	error?: string;
}

export const Route = createFileRoute("/login")({
	// A workspace that publishes nothing leads here inside the app, after a response without the server's header.
	head: () => ({ meta: [{ title: pageTitle("Sign in") }, { name: "robots", content: "noindex" }] }),
	staticData: { surface: "auth" },
	validateSearch: (search): LoginSearch => ({
		returnTo: typeof search.returnTo === "string" ? search.returnTo : undefined,
		error: typeof search.error === "string" ? search.error : undefined,
	}),
	component: LoginRoute,
});

function LoginRoute() {
	const providers = useSignInProviders();
	const { error, returnTo } = Route.useSearch();
	const { login, devLogin, isAuthenticated } = useAuth();
	const navigate = useNavigate();

	useEffect(() => {
		if (isAuthenticated) {
			void navigate({ href: safeReturnTo(returnTo), replace: true });
		}
	}, [isAuthenticated, navigate, returnTo]);

	// Account deletion reloads this route, so the Danger zone leaves a record behind. Read it on the
	// first render and clear it afterwards: a later reload must not repeat the notice.
	const [accountDeletionNotice] = useState(recentAccountDeletionNotice);
	useEffect(() => {
		clearAccountDeletedNotice();
	}, []);

	const pairing = /^\/pair(?:[?#]|$)/u.test(safeReturnTo(returnTo));
	const options =
		pairing && providers.status === "ready"
			? {
					...providers,
					providers: [...providers.providers].sort(
						(a, b) =>
							loginProvider(b.providerType).pairingPriority -
							loginProvider(a.providerType).pairingPriority,
					),
				}
			: providers;

	const passkey = usePasskeySignIn(returnTo);
	return (
		<LoginPage
			passkey={passkey}
			host={window.location.host}
			options={options}
			error={error}
			notice={accountDeletionNotice}
			onSignIn={(registrationId) => login(registrationId, returnTo)}
			onDevSignIn={async (username) => devLogin(username, returnTo)}
		/>
	);
}
