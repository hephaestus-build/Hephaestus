import type { BrowserContext } from "@playwright/test";

const ELEMENT = /<script type="application\/json" id="hephaestus-config">.*?<\/script>/su;

/**
 * Points the page at a fixture API: every page of `appOrigin` gets a config record whose `serverUrl` is `api`, in
 * place of the one the server wrote, or added when a static preview serves the page without one.
 */
export async function useFixtureApi(
	context: BrowserContext,
	appOrigin: string,
	api: string,
): Promise<void> {
	const record = {
		version: "",
		clientUrl: appOrigin,
		serverUrl: api,
		xsrfCookieName: "XSRF-TOKEN",
		// A name other than production or local would stand in front of every page title.
		deploymentEnvironment: "local",
		commit: "",
		startedAt: "2026-01-01T00:00:00Z",
		browserFaultReports: false,
		pageExperienceMetrics: false,
		pageTools: false,
		publicUsage: false,
	};
	const element = `<script type="application/json" id="hephaestus-config">${JSON.stringify(record).replaceAll("<", String.raw`\u003c`)}</script>`;
	await context.route(
		(url) => url.origin === appOrigin,
		async (route) => {
			if (route.request().resourceType() !== "document") {
				return route.fallback();
			}
			const response = await route.fetch();
			const html = await response.text();
			const page = html.replace(ELEMENT, "").replace("</head>", `${element}</head>`);
			return route.fulfill({ response, body: page });
		},
	);
}
