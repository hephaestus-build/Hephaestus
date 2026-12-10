import { screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";

import { pageBridge } from "@/lib/page-tools/bridge";
import { server } from "@/mocks/server";
import { sweepEach } from "@/test/confirm-sweep";
import { accountHandlers, workspaceHandlers } from "@/test/confirm-sweep-fixtures";
import { ACCOUNT_ROUTES, SWEPT_ROUTE_IDS, signedInPageIds } from "@/test/confirm-sweep-routes";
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
	sweepEach(ACCOUNT_ROUTES, () => [...accountHandlers, ...workspaceHandlers()]);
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
const CONSENTS_AND_GRANTS = [
	"Allow research use of my data",
	"Show me on public activity pages",
	"Public GitHub issues",
	"Mention my GitHub account (@octocat) on public issues",
	"Use your new channel messages",
	"Use my personal context in Slack DMs with Acme Slack",
	"Let this browser’s assistant use Hephaestus pages",
];

describe("consents, grants and the AI choice", () => {
	afterEach(() => {
		delete document.modelContext;
	});

	it("stay out of the page tools on User settings", async () => {
		// A browser that offers page tools, so that User settings shows Browser assistant.
		installModelContext();
		server.use(...accountHandlers, ...workspaceHandlers());
		renderRouteAt(ACCOUNT_ROUTES["/_authenticated/settings"].url);
		for (const name of CONSENTS_AND_GRANTS) {
			await screen.findByRole("switch", { name }, ROUTE_RENDER_WAIT);
		}
		const choices = await screen.findAllByRole("radio", undefined, ROUTE_RENDER_WAIT);

		const { agent } = await pageBridge();
		const labels = agent.snapshot().map((entry) => entry.label);
		for (const name of CONSENTS_AND_GRANTS) {
			expect(labels).not.toContain(name);
		}
		// The AI choice is a native radio group today, which the page tools do not reach either way.
		for (const choice of choices) {
			expect(choice.closest("[data-agent-hidden]")).not.toBeNull();
		}
	});

	it("stay out of the page tools on the reader's product feedback", async () => {
		server.use(...accountHandlers, ...workspaceHandlers());
		renderRouteAt(ACCOUNT_ROUTES["/_authenticated/product-feedback"].url);
		await screen.findByRole("switch", { name: "Allow public" }, ROUTE_RENDER_WAIT);

		const { agent } = await pageBridge();
		expect(agent.snapshot().map((entry) => entry.label)).not.toContain("Allow public");
	});
});
