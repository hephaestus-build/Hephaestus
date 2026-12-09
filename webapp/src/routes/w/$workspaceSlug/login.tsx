import { useQuery } from "@tanstack/react-query";
import { createFileRoute, redirect } from "@tanstack/react-router";

import { getWorkspaceOptions } from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import { LoginPage } from "@/components/auth/LoginPage";
import { useSignInProviders } from "@/hooks/use-sign-in-providers";
import { pageHead } from "@/lib/page-title";
import { hasText } from "@/lib/text";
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

	const { data: workspace } = useQuery({
		...getWorkspaceOptions({ path: { workspaceSlug } }),
		staleTime: 5 * 60 * 1000,
		retry: false,
	});

	const heading = hasText(workspace?.displayName)
		? `Sign in to ${workspace.displayName}`
		: "Sign in to your workspace";

	return (
		<LoginPage
			options={providers}
			title={heading}
			error={error}
			onSignIn={(registrationId) => login(registrationId, `/w/${workspaceSlug}`)}
			onDevSignIn={async (username) => devLogin(username, `/w/${workspaceSlug}`)}
		/>
	);
}
