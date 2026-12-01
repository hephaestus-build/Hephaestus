import { screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";

import { pageBridge } from "@/lib/page-tools/bridge";
import { server } from "@/mocks/server";
import { sweepEach } from "@/test/confirm-sweep";
import { accountHandlers, workspaceHandlers } from "@/test/confirm-sweep-fixtures";
import { MEMBER_ROUTES } from "@/test/confirm-sweep-routes";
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

describe("the confirm sweep over a member's workspace pages", () => {
	sweepEach(MEMBER_ROUTES, () => [...accountHandlers, ...workspaceHandlers()]);

	it("leaves the conversation drawer with an unread answer to the person", async () => {
		server.use(...accountHandlers, ...workspaceHandlers());
		renderRouteAt(MEMBER_ROUTES["/_authenticated/w/$workspaceSlug/activity"].url);
		await screen.findByRole("button", { name: "Ask Hephaestus, new answer" }, ROUTE_RENDER_WAIT);

		const { agent } = await pageBridge();
		expect(
			agent.snapshot().find((entry) => entry.label === "Ask Hephaestus, new answer"),
		).toMatchObject({
			confirm: "Opens your conversation with Hephaestus and marks its answers read.",
		});
	});
});
