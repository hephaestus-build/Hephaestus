import { useMutation } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import { createClient } from "@tumaet/hephaestus-sdk/generated/client";
import { unsubscribeEmailMutation } from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import { HOME_BACK_PARENT, PageBack } from "@/components/layout/PageBack";
import { EmailUnsubscribePage } from "@/components/settings/EmailUnsubscribePage";
import environment from "@/environment";
import { pageTitle } from "@/lib/page-title";

// This capability must work independently of stale sessions and CSRF cookies.
const anonymousClient = createClient({
	baseUrl: environment.serverUrl,
	credentials: "omit",
	referrerPolicy: "no-referrer",
});

export const Route = createFileRoute("/unsubscribe")({
	staticData: { surface: "auth" },
	head: () => ({
		meta: [{ title: pageTitle("Unsubscribe") }, { name: "robots", content: "noindex, nofollow" }],
	}),
	validateSearch: (search): { token?: string } => ({
		token: typeof search.token === "string" && search.token.length > 0 ? search.token : undefined,
	}),
	component: UnsubscribeRoute,
});

const HOME_BACK = <PageBack parent={HOME_BACK_PARENT} />;

function UnsubscribeRoute() {
	const { token } = Route.useSearch();
	return token !== undefined && token.length > 0 ? (
		<UnsubscribeConfirmation key={token} token={token} />
	) : (
		<EmailUnsubscribePage back={HOME_BACK} state={{ status: "invalid" }} />
	);
}

function UnsubscribeConfirmation({ token }: { token: string }) {
	const unsubscribe = useMutation(unsubscribeEmailMutation({ client: anonymousClient }));
	if (unsubscribe.isSuccess) {
		return <EmailUnsubscribePage back={HOME_BACK} state={{ status: "complete" }} />;
	}
	let status: "confirm" | "pending" | "error" = "confirm";
	if (unsubscribe.isPending) {
		status = "pending";
	} else if (unsubscribe.isError) {
		status = "error";
	}
	return (
		<EmailUnsubscribePage
			back={HOME_BACK}
			state={{
				status,
				onConfirm: () => {
					if (unsubscribe.isPending) {
						return;
					}
					unsubscribe.mutate({ path: { token }, body: { "List-Unsubscribe": "One-Click" } });
				},
			}}
		/>
	);
}
