import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";

import {
	SLACK_PERSONAL_CONTEXT_TERMS_VERSION,
	SlackPersonalContextField,
	type SlackPersonalContextFieldProps,
} from "./SlackPersonalContextField";

function field(props: Partial<Omit<SlackPersonalContextFieldProps, "onGrant" | "onRevoke">> = {}) {
	return {
		workspaceSlug: "hephaestustest",
		slackWorkspaceName: "hephaestus-test",
		granted: false,
		currentTermsVersion: SLACK_PERSONAL_CONTEXT_TERMS_VERSION,
		pending: false,
		onGrant: vi.fn(),
		onRevoke: vi.fn(),
		...props,
	} satisfies SlackPersonalContextFieldProps;
}

const SWITCH = { name: "Use my personal context in Slack DMs with hephaestus-test" };

describe("SlackPersonalContextField", () => {
	it("shows the terms beside the switch, and turns it on for the terms it shows", async () => {
		const props = field();
		render(<SlackPersonalContextField {...props} />);

		screen.getByText(/never uses your conversations in the app or the text of your private work/u);
		screen.getByText(/does not remove copies that Slack already has/u);
		expect(document.getElementById("slack-personal-context-hephaestustest-use")?.textContent).toBe(
			"Hephaestus does not use this yet.",
		);
		screen.getByText(/turns off when you leave this workspace, unlink Slack/u);
		await userEvent.click(screen.getByRole("switch", SWITCH));

		expect(props.onGrant.mock.calls).toStrictEqual([[SLACK_PERSONAL_CONTEXT_TERMS_VERSION]]);
		expect(props.onRevoke).not.toHaveBeenCalled();
	});

	it("says since when it is on, and turns it off with one action", async () => {
		const props = field({ granted: true, grantedAt: new Date(2026, 11, 2) });
		render(<SlackPersonalContextField {...props} />);

		screen.getByText("On since 2 December 2026.");
		await userEvent.click(screen.getByRole("switch", SWITCH));

		expect(props.onRevoke).toHaveBeenCalledOnce();
		expect(props.onGrant).not.toHaveBeenCalled();
	});

	it("holds the switch while a change is on its way", () => {
		render(<SlackPersonalContextField {...field({ pending: true })} />);

		expect(screen.getByRole("switch", SWITCH).getAttribute("aria-busy")).toBe("true");
	});

	it("offers no turning on when the terms changed after the page loaded", () => {
		render(<SlackPersonalContextField {...field({ problem: { kind: "termsChanged" } })} />);

		screen.getByText("The terms changed");
		expect(screen.getByRole("switch", SWITCH).getAttribute("aria-disabled")).toBe("true");
	});

	it("still turns it off when the terms are newer than the page", async () => {
		const props = field({
			granted: true,
			grantedAt: new Date(2026, 10, 2),
			currentTermsVersion: SLACK_PERSONAL_CONTEXT_TERMS_VERSION + 1,
		});
		render(<SlackPersonalContextField {...props} />);

		screen.getByText("The terms changed");
		await userEvent.click(screen.getByRole("switch", SWITCH));
		expect(props.onRevoke).toHaveBeenCalledOnce();
	});

	it("offers only turning off while a workspace admin paused Slack", async () => {
		const props = field({ granted: true, grantedAt: new Date(2026, 11, 2), paused: true });
		const { rerender } = render(<SlackPersonalContextField {...props} />);

		screen.getByText("Slack is paused");
		await userEvent.click(screen.getByRole("switch", SWITCH));
		expect(props.onRevoke).toHaveBeenCalledOnce();

		rerender(<SlackPersonalContextField {...props} granted={false} grantedAt={undefined} />);
		expect(screen.getByRole("switch", SWITCH).getAttribute("aria-disabled")).toBe("true");
	});

	it("says Slack is not connected here instead of an error", () => {
		render(<SlackPersonalContextField {...field({ problem: { kind: "notConnected" } })} />);

		screen.getByText("Slack is not connected here");
		expect(screen.queryByText("Your change was not saved")).toBeNull();
	});

	it("says a failed change was not saved", () => {
		render(
			<SlackPersonalContextField
				{...field({ problem: { kind: "failed", error: new Error("Network down") } })}
			/>,
		);

		screen.getByText("Your change was not saved");
	});
});
