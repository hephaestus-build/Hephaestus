import { createFileRoute } from "@tanstack/react-router";
import { useEffect } from "react";

import environment from "@/environment";
import { multiValue, nonEmpty } from "@/lib/search-params";
import { pageTitle } from "@/modules/platform/navigation/shared/page-title";
import { McpConsentContainer } from "./McpConsentContainer";
import type { McpAuthorizationError } from "./McpConsentPage";

const AUTHORIZATION_ERRORS: readonly McpAuthorizationError[] = [
	"INVALID_CLIENT",
	"INVALID_CLIENT_METADATA",
	"INVALID_REDIRECT_URI",
];

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/iu;

interface McpAuthorizeSearch {
	request?: string;
	error?: McpAuthorizationError;
	/** The scopes that the account left out. In the address, so that a reload or a new sign-in keeps the choice. */
	leftOut?: string[];
}

/**
 * The server's authorization endpoint sends the browser here three ways: with `request` once a consent
 * request waits, with `error` when the client cannot connect, and with the client's own authorization
 * parameters when nobody was signed in. The guard of `_authenticated` signs the account in first.
 */
export const Route = createFileRoute("/_authenticated/mcp/authorize")({
	staticData: { surface: "auth" },
	head: () => ({
		meta: [
			{ title: pageTitle("Connect an MCP client") },
			{ name: "robots", content: "noindex, nofollow" },
		],
	}),
	validateSearch: (search): McpAuthorizeSearch => ({
		request:
			typeof search.request === "string" && UUID.test(search.request) ? search.request : undefined,
		error: AUTHORIZATION_ERRORS.find((reason) => reason === search.error),
		leftOut: multiValue.parse(search.leftOut),
	}),
	component: McpAuthorizeRoute,
});

function McpAuthorizeRoute() {
	const { request, error, leftOut = [] } = Route.useSearch();
	const navigate = Route.useNavigate();
	const resumesAuthorization = request === undefined && error === undefined;

	useEffect(() => {
		if (resumesAuthorization) {
			// Signed in now, so the server's authorization endpoint can create the consent request.
			window.location.replace(
				`${environment.serverUrl}/mcp/oauth/authorize${window.location.search}`,
			);
		}
	}, [resumesAuthorization]);

	return (
		<McpConsentContainer
			request={request}
			refusal={error}
			leftOut={leftOut}
			onLeftOutChange={async (next) =>
				navigate({
					search: { request, leftOut: nonEmpty(next) },
					replace: true,
					resetScroll: false,
				})
			}
		/>
	);
}
