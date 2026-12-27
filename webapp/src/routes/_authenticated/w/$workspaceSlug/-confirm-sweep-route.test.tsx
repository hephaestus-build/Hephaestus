import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { assert, describe, expect, it, vi } from "vitest";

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

	it("leaves the conversation link with an unread answer to the person", async () => {
		server.use(...accountHandlers, ...workspaceHandlers());
		renderRouteAt(MEMBER_ROUTES["/_authenticated/w/$workspaceSlug/activity"].url);
		const link = await screen.findByRole(
			"link",
			{ name: "Ask Hephaestus, new answer" },
			ROUTE_RENDER_WAIT,
		);
		const { agent } = await pageBridge();
		expect(link.dataset.agentConfirm).toBe(
			"Opens your conversation with Hephaestus and marks its answers read.",
		);
		const user = userEvent.setup();
		await user.click(screen.getByRole("button", { name: "Search pages and actions" }));
		await screen.findByRole("option", { name: "Ask about this page" }, ROUTE_RENDER_WAIT);
		const command = agent.snapshot().find((entry) => entry.component === "command");
		assert.isDefined(command);
		const result = await agent.act({
			steps: [{ ref: command.ref, action: "run", args: ["ask-hephaestus:page"] }],
		});
		expect(result.ok).toBe(false);
		screen.getByRole("option", { name: "Ask about this page" });
		await user.keyboard("{Escape}");
		await screen.findByRole("link", { name: "Ask Hephaestus, new answer" });
	});
});
