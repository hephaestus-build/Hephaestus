import { createFileRoute, redirect } from "@tanstack/react-router";

import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { resolveCurrentUser } from "@/runtime/auth/guard";
import { safeReturnTo } from "@/runtime/auth/return-to";
import { consentIsAnswered } from "./consent-cache";
import { ConsentContainer } from "./ConsentContainer";

interface ConsentSearch {
	returnTo?: string;
}

export const Route = createFileRoute("/consent")({
	head: pageHead("Terms and consent"),
	staticData: { surface: "auth" },
	validateSearch: (search): ConsentSearch => ({
		returnTo: typeof search.returnTo === "string" ? search.returnTo : undefined,
	}),
	beforeLoad: async ({ context, search }) => {
		const user = await resolveCurrentUser(context.queryClient);
		if (!user) {
			throw redirect({ to: "/login", search: { returnTo: safeReturnTo(search.returnTo) } });
		}
		if (await consentIsAnswered(context.queryClient)) {
			throw redirect({ href: safeReturnTo(search.returnTo) });
		}
	},
	component: ConsentRoute,
});

function ConsentRoute() {
	return <ConsentContainer returnTo={Route.useSearch().returnTo} />;
}
