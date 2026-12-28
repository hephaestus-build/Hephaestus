import { createFileRoute, redirect } from "@tanstack/react-router";

import { useLoginNavigation } from "@/areas/accounts/hooks/use-login-navigation";
import { lastStartPage } from "@/areas/mentor/home/start-page";
import { LandingPage } from "@/areas/site/landing/LandingPage";
import { pageHead } from "@/lib/page-title";
import { consentIsPending, resolveCurrentUser } from "@/runtime/auth/guard";

export const Route = createFileRoute("/")({
	head: pageHead("An open-source AI mentor for learning through real project work"),
	staticData: { surface: "bleed" },
	beforeLoad: async ({ context }) => {
		const user = await resolveCurrentUser(context.queryClient);
		if (!user) {
			return;
		}
		if (await consentIsPending(context.queryClient)) {
			throw redirect({
				to: "/consent",
				search: { returnTo: "/" },
				mask: { to: "/" },
			});
		}
		const lastPage = lastStartPage(String(user.id));
		throw redirect({ href: lastPage ?? "/home", replace: true });
	},
	component: LandingContainer,
});

function LandingContainer() {
	const openLogin = useLoginNavigation();
	return <LandingPage onSignIn={openLogin} />;
}
