import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import { SlackPersonalContextField } from "./SlackPersonalContextField";

const SWITCH = { name: "Use my personal context in Slack DMs with hephaestus-test" };

describe("SlackPersonalContextField", () => {
	it("says since when it is on, and turns it off with one action", async () => {
		const onRevoke = vi.fn();
		render(
			<SlackPersonalContextField
				workspaceSlug="hephaestustest"
				slackWorkspaceName="hephaestus-test"
				grantedAt={new Date(2026, 11, 2)}
				pending={false}
				onRevoke={onRevoke}
			/>,
		);

		screen.getByText("On since 2 December 2026.");
		await userEvent.click(screen.getByRole("switch", SWITCH));

		expect(onRevoke).toHaveBeenCalledOnce();
	});
});
