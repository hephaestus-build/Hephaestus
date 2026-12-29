import { afterEach, describe, expect, it, vi } from "vitest";

const record = {
	version: "v1.2.3",
	clientUrl: "https://app.example.test",
	serverUrl: "https://app.example.test/api",
	xsrfCookieName: "__Host-XSRF-TOKEN",
	deploymentEnvironment: "staging",
	commit: "a".repeat(40),
	startedAt: "2026-12-29T09:15:00.123456Z",
	browserFaultReports: true,
	pageExperienceMetrics: true,
	pageTools: true,
	publicUsage: true,
};

/** The module reads the config record once, at import, so each case loads it afresh. */
async function environmentFor(config: unknown) {
	vi.resetModules();
	document.head.replaceChildren();
	if (config !== undefined) {
		const element = document.createElement("script");
		element.type = "application/json";
		element.id = "hephaestus-config";
		element.textContent = JSON.stringify(config);
		document.head.append(element);
	}
	const { default: environment } = await import("./index");
	return environment;
}

afterEach(() => {
	vi.unstubAllEnvs();
	document.head.replaceChildren();
});

describe("config record", () => {
	it("takes every value from the record that the server writes into the page", async () => {
		const environment = await environmentFor(record);

		expect(environment.version).toBe("1.2.3");
		expect(environment.clientUrl).toBe("https://app.example.test");
		expect(environment.serverUrl).toBe("https://app.example.test/api");
		expect(environment.deployment.name).toBe("Staging");
		expect(environment.build.commit).toBe("a".repeat(40));
		expect(environment.browserFaultReports).toBe(true);
		expect(environment.pageExperienceMetrics).toBe(true);
		expect(environment.pageTools).toBe(true);
		expect(environment.publicUsage).toBe(true);
	});

	it("refuses a record that does not have the server's shape", async () => {
		await expect(environmentFor({ ...record, serverUrl: 42 })).rejects.toThrow(/serverUrl/u);
	});
});

describe("deployment name", () => {
	it.each([
		["production", "Production"],
		["preview", "Preview"],
		["capacity-bench", "Capacity-bench"],
	])("names the deployment %j %s, never Local", async (deploymentEnvironment, name) => {
		const { deployment } = await environmentFor({ ...record, deploymentEnvironment });

		expect(deployment.name).toBe(name);
	});
});

describe("deployment name beside production", () => {
	it.each([
		["staging", "Staging"],
		["production", undefined],
		// What a server reports when nobody set the name.
		["local", undefined],
	])("shows for %j the name %s", async (deploymentEnvironment, name) => {
		const { deployment } = await environmentFor({ ...record, deploymentEnvironment });

		expect(deployment.nameBesideProduction).toBe(name);
	});
});

describe("development server", () => {
	it("names the branch and the commit of its checkout", async () => {
		vi.resetModules();
		document.head.innerHTML =
			'<meta name="hephaestus-branch" content="feat/x"><meta name="hephaestus-commit" content="abc1234">';
		const { default: environment } = await import("./index");

		expect(environment.build).toMatchObject({ branch: "feat/x", commit: "abc1234" });
	});
});

describe("CSRF cookie name", () => {
	it("keeps the name the server sets, which local http E2E needs without the __Host- prefix", async () => {
		const environment = await environmentFor({ ...record, xsrfCookieName: "XSRF-TOKEN" });

		expect(environment.xsrfCookieName).toBe("XSRF-TOKEN");
	});
});

describe("without a config record", () => {
	it("keeps a production build on its own origin", async () => {
		vi.stubEnv("DEV", false);
		const environment = await environmentFor(undefined);

		expect(environment.clientUrl).toBe(window.location.origin);
		expect(environment.serverUrl).toBe(`${window.location.origin}/api`);
		expect(environment.xsrfCookieName).toBe("__Host-XSRF-TOKEN");
		expect(environment.deployment.name).toBeUndefined();
		expect(environment.browserFaultReports).toBe(false);
		expect(environment.pageExperienceMetrics).toBe(false);
		expect(environment.pageTools).toBe(false);
	});

	it("names the development server's run Local", async () => {
		vi.stubEnv("MODE", "development");
		const environment = await environmentFor(undefined);

		expect(environment.deployment.name).toBe("Local");
		expect(environment.version).toBe("DEV");
	});
});
