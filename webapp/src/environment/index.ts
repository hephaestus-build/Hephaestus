import { z } from "zod";

/**
 * The config record that the server writes into `index.html` (ADR 0100; server `core.webapp.WebAppConfig`). The
 * development server serves the page without one, so every value has a default for a run on this origin.
 */
declare const __DEV_FLAGS__: {
	browserFaultReports: boolean;
	pageExperienceMetrics: boolean;
	pageTools: boolean;
};

const configRecord = z.object({
	version: z.string(),
	clientUrl: z.string(),
	serverUrl: z.string(),
	xsrfCookieName: z.string(),
	deploymentEnvironment: z.string(),
	commit: z.string(),
	browserFaultReports: z.boolean().optional(),
	pageExperienceMetrics: z.boolean().optional(),
	pageTools: z.boolean().optional(),
	publicUsage: z.boolean(),
});

/** The element's text is JSON from this deployment's server. A record that does not parse is a packaging fault. */
function readConfigRecord(): z.infer<typeof configRecord> | undefined {
	const text = document.querySelector("script#hephaestus-config")?.textContent ?? "";
	return text === "" ? undefined : configRecord.parse(JSON.parse(text));
}

const record = readConfigRecord();
// oxlint-disable-next-line unicorn/no-typeof-undefined -- Storybook can load without this Vite define.
const devFlags = typeof __DEV_FLAGS__ === "undefined" ? undefined : __DEV_FLAGS__;

/** The CSRF double-submit cookie of a deployment, which the `prod` profile requires to be secure. */
const SECURE_XSRF_COOKIE_NAME = "__Host-XSRF-TOKEN";

const DEPLOYMENT_NAMES: Record<string, string> = {
	unknown: "Unknown",
	production: "Production",
	staging: "Staging",
	local: "Local",
};
const deploymentEnvironment =
	record?.deploymentEnvironment ?? (import.meta.env.DEV ? "local" : "unknown");
const version = record?.version.replace(/^v/u, "") ?? "";

const environment = {
	version: version === "" ? "DEV" : version,
	deployment: {
		environment: deploymentEnvironment,
		// An operator can name a deployment anything, such as `dev`: the header shows that name, never a wrong one.
		name:
			DEPLOYMENT_NAMES[deploymentEnvironment] ??
			deploymentEnvironment.charAt(0).toUpperCase() + deploymentEnvironment.slice(1),
		isProduction: deploymentEnvironment === "production",
	},
	clientUrl: record?.clientUrl ?? window.location.origin,
	// The development server proxies `/api` to this worktree's server.
	serverUrl: record?.serverUrl ?? `${window.location.origin}/api`,
	// `__Host-`-prefixed in production; dropped for local http E2E, where the browser rejects `__Host-` cookies.
	xsrfCookieName: record?.xsrfCookieName ?? SECURE_XSRF_COOKIE_NAME,

	buildInfo: {
		commit: record?.commit ?? "",
	},

	/** The operator's switch for browser fault reports. Anonymous pages read it here, not from the reader's flags. */
	browserFaultReports: record
		? (record.browserFaultReports ?? false)
		: (devFlags?.browserFaultReports ?? false),
	pageExperienceMetrics: record
		? (record.pageExperienceMetrics ?? false)
		: (devFlags?.pageExperienceMetrics ?? false),
	pageTools: record ? (record.pageTools ?? false) : (devFlags?.pageTools ?? false),

	/** Whether Hephaestus in numbers was on when the server wrote this page. */
	publicUsage: record?.publicUsage ?? false,
};

export default environment;
