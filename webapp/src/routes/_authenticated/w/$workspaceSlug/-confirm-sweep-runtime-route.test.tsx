import { screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

import { pageBridge } from "@/lib/page-tools/bridge";
import { toolsOnPage } from "@/lib/page-tools/tools-on-page";
import { server } from "@/mocks/server";
import { SWEEP_TIMEOUT, sweepEach, sweepRoute } from "@/test/confirm-sweep";
import { accountHandlers, workspaceHandlers } from "@/test/confirm-sweep-fixtures";
import { RUNTIME_ROUTES } from "@/test/confirm-sweep-routes";

// The production `allow`, which the sweep also reads to count the places that `query` opened.
vi.mock("@/lib/page-tools/allow", async (original) => {
	const { sweptAllow } = await import("@/test/confirm-sweep");
	return sweptAllow(original);
});
vi.mock("@/components/ui/tooltip", async () => {
	const { sweptTooltip } = await import("@/test/confirm-sweep");
	return sweptTooltip();
});

describe("the confirm sweep over workflow runs, workflows and mentor activity", () => {
	const { "/_authenticated/w/$workspaceSlug/mentor": mentor, ...otherRoutes } = RUNTIME_ROUTES;
	sweepEach(otherRoutes, () => [...accountHandlers, ...workspaceHandlers()]);

	// The page holds the reader's tasks, notes and automations. It keeps all of them out of the page tools.
	it(
		`${mentor.url} exposes nothing to page tools`,
		{ timeout: SWEEP_TIMEOUT },
		async ({ signal }) => {
			server.use(...accountHandlers, ...workspaceHandlers());
			const report = await sweepRoute(mentor, signal);
			screen.getByRole("tab", { name: "Notes" });
			expect(report.writes).toStrictEqual([]);
			expect(report.cut).toBe(false);
			expect(report.entries).toBe(0);
			const { agent } = await pageBridge();
			expect(toolsOnPage(agent).snapshot()).toStrictEqual([]);
		},
	);
});
