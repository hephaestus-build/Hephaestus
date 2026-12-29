import { z } from "zod";

declare const __DEV_FLAGS__: {
	browserFaultReports: boolean;
	pageExperienceMetrics: boolean;
	pageTools: boolean;
};

/**
 * The config record that the server writes into `index.html` (ADR 0100; server `WebAppIndex`). The
 * development server serves the page without one, so every value has a default for a run on this origin.
 */
const configRecord = z.object({
	version: z.string(),
	clientUrl: z.string(),
	serverUrl: z.string(),
	xsrfCookieName: z.string(),
	deploymentEnvironment: z.string(),
	commit: z.string(),
	startedAt: z.iso.datetime(),
	browserFaultReports: z.boolean(),
	pageExperienceMetrics: z.boolean(),
	pageTools: z.boolean(),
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

/** What the development server writes in place of a record (`tools/checkout-meta.ts`). */
function checkoutMeta(name: "branch" | "commit") {
	return document.querySelector<HTMLMetaElement>(`meta[name="hephaestus-${name}"]`)?.content ?? "";
}

/** The CSRF double-submit cookie of a deployment, which the `prod` profile requires to be secure. */
const SECURE_XSRF_COOKIE_NAME = "__Host-XSRF-TOKEN";

/**
 * The name that the operator gave this deployment, such as "Staging". The server reports `local` when they
 * gave none, which says nothing about a real server. Only the development server, without a record, is local.
 */
function readDeploymentName(): string | undefined {
	if (record === undefined) {
		return import.meta.env.MODE === "development" ? "Local" : undefined;
	}
	const name = record.deploymentEnvironment.trim();
	return name === "" || name === "local" ? undefined : name.charAt(0).toUpperCase() + name.slice(1);
}

const deploymentName = readDeploymentName();
const version = record?.version.replace(/^v/u, "") ?? "";

const environment = {
	version: version === "" ? "DEV" : version,
	deployment: {
		name: deploymentName,
		/** The name where the shell and the page titles show it, to tell this deployment from production. */
		nameBesideProduction: deploymentName === "Production" ? undefined : deploymentName,
	},
	clientUrl: record?.clientUrl ?? window.location.origin,
	// The development server proxies `/api` to this worktree's server.
	serverUrl: record?.serverUrl ?? `${window.location.origin}/api`,
	// `__Host-`-prefixed in production; dropped for local http E2E, where the browser rejects `__Host-` cookies.
	xsrfCookieName: record?.xsrfCookieName ?? SECURE_XSRF_COOKIE_NAME,

	/** What runs on this server. */
	build: {
		version: version === "" ? "Development build" : version,
		commit: record?.commit ?? checkoutMeta("commit"),
		branch: record === undefined ? checkoutMeta("branch") : "",
		startedAt: record?.startedAt,
	},

	/** The operator's switch for browser fault reports, also available on signed-out pages. */
	browserFaultReports: record
		? record.browserFaultReports
		: (devFlags?.browserFaultReports ?? false),
	pageExperienceMetrics: record
		? record.pageExperienceMetrics
		: (devFlags?.pageExperienceMetrics ?? false),
	pageTools: record ? record.pageTools : (devFlags?.pageTools ?? false),

	/** Whether Hephaestus in numbers was on when the server wrote this page. */
	publicUsage: record?.publicUsage ?? false,
};

export default environment;
