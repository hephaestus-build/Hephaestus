import { createFileRoute } from "@tanstack/react-router";

import { PairingApprovalPage } from "@/modules/organizations/workspaces/pairing/PairingApprovalPage";
import { PairingContainer } from "@/modules/organizations/workspaces/pairing/PairingContainer";
import { pageTitle } from "@/modules/platform/navigation/shared/page-title";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/iu;

// The parent route signs the account in and returns it to this address.
export const Route = createFileRoute("/_authenticated/pair")({
	staticData: { surface: "auth" },
	head: () => ({
		meta: [
			{ title: pageTitle("Connect an editor") },
			{ name: "robots", content: "noindex, nofollow" },
		],
	}),
	validateSearch: (search): { request?: string } => ({
		request:
			typeof search.request === "string" && UUID.test(search.request)
				? search.request.toLowerCase()
				: undefined,
	}),
	component: PairRoute,
});

function PairRoute() {
	const { request } = Route.useSearch();
	if (request === undefined) {
		return <PairingApprovalPage state={{ step: "no-request" }} />;
	}
	return <PairingContainer key={request} request={request} />;
}
