import { createFileRoute, redirect } from "@tanstack/react-router";

import { LoginPage } from "@/modules/accounts/signin/LoginPage";
import { usePasskeySignIn } from "@/modules/accounts/signin/use-passkey-sign-in";
import { useSignInProviders } from "@/modules/accounts/signin/use-sign-in-providers";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { useAuth } from "@/runtime/auth/AuthContext";
import { resolveCurrentUser } from "@/runtime/auth/guard";

interface WorkspaceLoginSearch {
	error?: string;
}

export const Route = createFileRoute("/w/$workspaceSlug/login")({
	head: pageHead("Sign in"),
	staticData: { surface: "auth" },
	validateSearch: (search): WorkspaceLoginSearch => ({
		error: typeof search.error === "string" ? search.error : undefined,
	}),
	beforeLoad: async ({ context, params }) => {
		const user = await resolveCurrentUser(context.queryClient);
		if (user) {
			throw redirect({
				to: "/w/$workspaceSlug",
				params: { workspaceSlug: params.workspaceSlug },
			});
		}
	},
	component: WorkspaceLoginRoute,
});

function WorkspaceLoginRoute() {
	const providers = useSignInProviders();
	const { workspaceSlug } = Route.useParams();
	const { error } = Route.useSearch();
	const { login, devLogin } = useAuth();

	// A signed-in reader never sees this page, and the workspace's name is not public: the heading
	// names no workspace, so an anonymous visitor learns nothing about the tenant.
	const passkey = usePasskeySignIn(`/w/${workspaceSlug}`);
	return (
		<LoginPage
			passkey={passkey}
			host={window.location.host}
			options={providers}
			title="Sign in to your workspace"
			error={error}
			onSignIn={(registrationId) => login(registrationId, `/w/${workspaceSlug}`)}
			onDevSignIn={async (username) => devLogin(username, `/w/${workspaceSlug}`)}
		/>
	);
}
