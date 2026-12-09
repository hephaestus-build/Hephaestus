import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import type { WorkspaceProviders } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { server } from "@/mocks/server";
import { loadRouteCode, renderRouteAt, ROUTE_RENDER_WAIT } from "@/test/router-harness";

beforeAll(
	async () => loadRouteCode("/workspaces/new", "/workspaces/new/github"),
	ROUTE_RENDER_WAIT.timeout,
);

function serveProviders(providers: WorkspaceProviders) {
	server.use(http.get("*/workspaces/providers", () => HttpResponse.json(providers)));
}

describe("workspace provider availability", () => {
	it("shows the empty state without a GitHub setup link when no provider is configured", async () => {
		serveProviders({ creationPolicy: "SELF_SERVICE" });
		renderRouteAt("/workspaces/new");

		await screen.findByText(
			"No providers are available. Contact an instance admin.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(
			screen.queryByRole("link", { name: /^GitHub Install the Hephaestus GitHub App/u }),
		).toBeNull();
	});

	it("hides GitHub setup when the installation URL arrives blank", async () => {
		serveProviders({ creationPolicy: "SELF_SERVICE", github: { appInstallationUrl: "" } });
		renderRouteAt("/workspaces/new");

		await screen.findByText(
			"No providers are available. Contact an instance admin.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(
			screen.queryByRole("link", { name: /^GitHub Install the Hephaestus GitHub App/u }),
		).toBeNull();
	});

	it("keeps GitLab available when GitHub is not configured", async () => {
		serveProviders({
			creationPolicy: "SELF_SERVICE",
			gitlab: { defaultServerUrl: "https://gitlab.com" },
		});
		renderRouteAt("/workspaces/new");

		const gitlab = await screen.findByRole(
			"link",
			{ name: /^GitLab Connect with an access token/u },
			ROUTE_RENDER_WAIT,
		);
		expect(gitlab.getAttribute("href")).toBe("/workspaces/new/gitlab");
		expect(
			screen.queryByRole("link", { name: /^GitHub Install the Hephaestus GitHub App/u }),
		).toBeNull();
	});

	it("explains unavailable GitHub setup when visiting its route directly", async () => {
		serveProviders({ creationPolicy: "SELF_SERVICE" });
		renderRouteAt("/workspaces/new/github");

		await screen.findByText("GitHub App not configured", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("link", { name: /Install GitHub App/u })).toBeNull();
		// The installation URL is a chart value, so the notice opens the admin guide's setup steps.
		const setup = screen.getByRole("link", {
			name: /^set up the GitHub App\s*\(opens in a new tab\)$/u,
		});
		expect(setup.getAttribute("href")).toMatch(/\/admin\/github-integration#github-app-mode$/u);
	});

	it("opens setup with the configured GitHub App installation link", async () => {
		const user = userEvent.setup();
		const installationUrl = "https://github.com/apps/hephaestus/installations/new";
		serveProviders({
			creationPolicy: "SELF_SERVICE",
			github: { appInstallationUrl: installationUrl },
		});
		renderRouteAt("/workspaces/new");

		await user.click(
			await screen.findByRole(
				"link",
				{ name: /^GitHub Install the Hephaestus GitHub App/u },
				ROUTE_RENDER_WAIT,
			),
		);
		const install = await screen.findByRole(
			"link",
			{ name: /Install GitHub App/u },
			ROUTE_RENDER_WAIT,
		);
		expect(install.getAttribute("href")).toBe(installationUrl);
	});
});
