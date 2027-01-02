import { createFileRoute } from "@tanstack/react-router";

import { HOME_BACK_PARENT, PageBack } from "@/components/patterns/details/PageBack";
import { pageTitle } from "@/modules/platform/navigation/shared/page-title";
import { EmailUnsubscribePage } from "./EmailUnsubscribePage";
import { useUnsubscribe } from "./use-unsubscribe";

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
	const unsubscribe = useUnsubscribe(token);
	if (unsubscribe.isSuccess) {
		return (
			<EmailUnsubscribePage
				back={HOME_BACK}
				state={{ status: unsubscribe.disabled === true ? "complete" : "invalid" }}
			/>
		);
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
				onConfirm: unsubscribe.confirm,
			}}
		/>
	);
}
