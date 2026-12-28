import { screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";

import environment from "@/environment";
import { pageBridge } from "@/lib/page-tools/bridge";
import { toolsOnPage } from "@/lib/page-tools/tools-on-page";
import { server } from "@/mocks/server";
import { SWEEP_TIMEOUT, sweepEach, sweepRoute } from "@/test/confirm-sweep";
import { accountHandlers, workspaceHandlers } from "@/test/confirm-sweep-fixtures";
import {
	ACCOUNT_ROUTES,
	SETTINGS_SECTION_ROUTES,
	SWEPT_ROUTE_IDS,
	signedInPageIds,
} from "@/test/confirm-sweep-routes";
import { installModelContext } from "@/test/model-context";
import { ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

// The production `allow`, which the sweep also reads to count the places that `query` opened.
vi.mock("@/lib/page-tools/allow", async (original) => {
	const { sweptAllow } = await import("@/test/confirm-sweep");
	return sweptAllow(original);
});
vi.mock("@/components/ui/tooltip", async () => {
	const { sweptTooltip } = await import("@/test/confirm-sweep");
	return sweptTooltip();
});

describe("the confirm sweep over the reader's own pages", () => {
	const {
		"/_authenticated/mcp/authorize": mcp,
		"/_authenticated/pair": pairing,
		...otherRoutes
	} = ACCOUNT_ROUTES;
	sweepEach({ ...otherRoutes, ...SETTINGS_SECTION_ROUTES }, () => [
		...accountHandlers,
		...workspaceHandlers(),
	]);

	// Every control on these pages belongs to a grant. Only the person may act on it (ADR 0170 decision 4).
	it.for([
		{ route: mcp, approve: "Allow", decline: "Deny" },
		{ route: pairing, approve: "Approve", decline: "Decline" },
	])(
		"$route.url exposes no approval controls to page tools",
		{ timeout: SWEEP_TIMEOUT },
		async ({ route, approve, decline }, { signal }) => {
			server.use(...accountHandlers, ...workspaceHandlers());
			const report = await sweepRoute(route, signal);
			screen.getByRole("button", { name: approve });
			screen.getByRole("button", { name: decline });
			expect(report.writes).toStrictEqual([]);
			expect(report.cut).toBe(false);
			expect(report.entries).toBe(0);
			const { agent } = await pageBridge();
			expect(toolsOnPage(agent).snapshot()).toStrictEqual([]);
		},
	);
});

describe("the confirm sweep", () => {
	it("renders every signed-in page", () => {
		expect(
			new Set(SWEPT_ROUTE_IDS),
			"Add each new signed-in page to a group in src/test/confirm-sweep-routes.ts.",
		).toStrictEqual(new Set(signedInPageIds()));
	});
});

/**
 * The switches that change a consent or a grant, by their names. A change that a page tool made to
 * one of them would be a bad record, even though it can be reversed (ADR 0170 decision 4).
 */
const CONSENTS = [
	"Allow research use of my data",
	"Public activity",
	"Public GitHub issues",
	"Mention @octocat on public issues",
	"Use your channel messages in Acme",
	"Use my personal context in Slack DMs with Acme Slack",
];

describe("consents, grants and the AI choice", () => {
	const { pageTools } = environment;

	afterEach(() => {
		environment.pageTools = pageTools;
		delete document.modelContext;
	});

	it.each([
		["ai", ["Browser assistant"]],
		["privacy", CONSENTS],
	])("stay out of the page tools in the section %s of the settings", async (section, names) => {
		// A browser that offers page tools, so that the settings show Browser assistant.
		environment.pageTools = true;
		installModelContext();
		server.use(...accountHandlers, ...workspaceHandlers());
		renderRouteAt(`/settings/${section}`);
		for (const name of names) {
			await screen.findByRole("switch", { name }, ROUTE_RENDER_WAIT);
		}

		const { agent } = await pageBridge();
		const labels = agent.snapshot().map((entry) => entry.label);
		for (const name of names) {
			expect(labels).not.toContain(name);
		}
	});

	// A native radio group today, which the page tools do not reach either way.
	it("keep the AI choice out of the page tools", async () => {
		server.use(...accountHandlers, ...workspaceHandlers());
		renderRouteAt("/settings/ai");
		const choices = await screen.findAllByRole("radio", undefined, ROUTE_RENDER_WAIT);
		for (const choice of choices) {
			expect(choice.closest("[data-agent-hidden]")).not.toBeNull();
		}
	});

	it("stay out of the page tools on the reader's product feedback", async () => {
		server.use(...accountHandlers, ...workspaceHandlers());
		renderRouteAt(ACCOUNT_ROUTES["/_authenticated/product-feedback"].url);
		await screen.findByRole("switch", { name: "Allow a public issue" }, ROUTE_RENDER_WAIT);

		const { agent } = await pageBridge();
		expect(agent.snapshot().map((entry) => entry.label)).not.toContain("Allow a public issue");
	});
});
