import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { assert, describe, expect, it, vi } from "vitest";

import { pageBridge } from "@/lib/page-tools/bridge";
import { server } from "@/mocks/server";
import { learningReads } from "@/modules/learning/entry/learning-server-fixture";
import { expectWholePage, readRoute, sweepEach } from "@/test/confirm-sweep";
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

const marked = (element: HTMLElement) => element.closest("[data-agent-hidden]") !== null;

describe("the confirm sweep over a member's workspace pages", () => {
	sweepEach(MEMBER_ROUTES, () => [...learningReads, ...accountHandlers, ...workspaceHandlers()]);

	it("keeps other people's work and names out of page tools, including closed sections", async ({
		signal,
	}) => {
		server.use(...learningReads, ...accountHandlers, ...workspaceHandlers());
		const route = MEMBER_ROUTES["/_authenticated/w/$workspaceSlug/work"];
		const read = await readRoute(route, signal, async () => {
			await screen.findAllByText(
				"Show open work on the Activity page",
				undefined,
				ROUTE_RENDER_WAIT,
			);
		});
		expect(read.text).not.toContain("Bob Brenner");
		expect(read.text).not.toContain("Show open work on the Activity page");
		expect(read.text).not.toContain("Group the timeline by the work it happened on");
		expect(read.text).toContain("Time range");
		expectWholePage(read);
		// The tools list no plain link today, so the text above stays out also without the markers.
		// The markers keep it out once a row has a control.
		const waiting = screen.getAllByText("Show open work on the Activity page");
		expect(waiting.map(marked)).toStrictEqual(waiting.map(() => true));
		const group = screen.getByRole("button", { name: "Pull requests" });
		expect(marked(group)).toBe(true);
		await userEvent.setup().click(group);
		expect(marked(await screen.findByText("Group the timeline by the work it happened on"))).toBe(
			true,
		);
	});

	it("leaves the conversation link with an unread answer to the person", async () => {
		server.use(...learningReads, ...accountHandlers, ...workspaceHandlers());
		renderRouteAt(MEMBER_ROUTES["/_authenticated/w/$workspaceSlug/work"].url);
		const link = await screen.findByRole(
			"link",
			{ name: "Mentoring, new answer" },
			ROUTE_RENDER_WAIT,
		);
		const { agent } = await pageBridge();
		expect(link.dataset.agentConfirm).toBe(
			"Opens your conversation with Hephaestus and marks its answers read.",
		);
		const user = userEvent.setup();
		await user.click(screen.getByRole("button", { name: "Search pages and actions" }));
		await screen.findByRole("option", { name: "Ask from this page" }, ROUTE_RENDER_WAIT);
		const command = agent.snapshot().find((entry) => entry.component === "command");
		assert.isDefined(command);
		const result = await agent.act({
			steps: [{ ref: command.ref, action: "run", args: ["ask-hephaestus:page"] }],
		});
		expect(result.ok).toBe(false);
		screen.getByRole("option", { name: "Ask from this page" });
		await user.keyboard("{Escape}");
		await screen.findByRole("link", { name: "Mentoring, new answer" });
	});
});
