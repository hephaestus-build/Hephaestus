import { expect, fn, within } from "storybook/test";
import preview, { modalDocs } from "#.storybook/preview";

import type { AuthEventView } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

import { AdminAuditEventDetailSheet } from "./AdminAuditEventDetailSheet";

const failedSignIn: AuthEventView = {
	id: 418,
	elevatedViaInstanceAdmin: false,
	occurredAt: new Date("2026-07-24T09:14:32Z"),
	eventType: "LOGIN_FAILED",
	result: "FAILURE",
	failureReason: "The identity provider rejected the code.",
	accountId: 7,
	account: { id: 7, displayName: "Ada Lovelace", email: "ada@example.com" },
	ipAddress: "203.0.113.24",
	userAgent: "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_6) AppleWebKit/605.1.15 Safari/605.1.15",
	details: JSON.stringify({
		provider: "github",
		error: "invalid_grant",
		errorDescription: "The code passed is incorrect or expired.",
		redirectUri: "https://hephaestus.example.com/login/oauth2/code/github",
	}),
};

const meta = preview.meta({
	component: AdminAuditEventDetailSheet,
	parameters: { docs: modalDocs, layout: "fullscreen" },
	tags: ["autodocs"],
	args: { event: failedSignIn, open: true, onOpenChange: fn() },
});

/** The raw data is the event's JSON as stored, set as code and copyable whole. */
export const Default = meta.story({
	play: async () => {
		const body = within(document.body);
		await expectSettledVisible(await body.findByText("The identity provider rejected the code."));
		await expect(body.getByRole("button", { name: "Copy raw data" })).toBeEnabled();
		await expect(body.getByText("Raw data").nextElementSibling).toHaveTextContent(
			'"error": "invalid_grant"',
		);
	},
});

/** Focus on the copy button shows its hint. One Escape closes the hint and the sheet. */
export const EscapeFromCopyButton = meta.story({
	play: async ({ args, userEvent }) => {
		const body = within(document.body);
		const copy = await body.findByRole("button", { name: "Copy raw data" });
		await expectSettledVisible(copy);
		await userEvent.tab();
		for (let step = 0; step < 5 && document.activeElement !== copy; step += 1) {
			await userEvent.tab();
		}
		await expect(copy).toHaveFocus();
		await expect(await body.findByRole("tooltip")).toHaveTextContent("Copy raw data");
		await userEvent.keyboard("{Escape}");
		await expect(args.onOpenChange).toHaveBeenCalledOnce();
		await expect(args.onOpenChange).toHaveBeenCalledWith(false, expect.anything());
	},
});

/** An event that stored no details says so, and offers nothing to copy. */
export const NoRawData = meta.story({
	args: { event: { ...failedSignIn, details: undefined } },
	play: async () => {
		const body = within(document.body);
		await expectSettledVisible(await body.findByText("Raw data"));
		await expect(body.queryByRole("button", { name: "Copy raw data" })).toBeNull();
	},
});

/** A long value scrolls inside the raw data, so the sheet keeps the width of the screen. */
export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		const body = within(document.body);
		await expectSettledVisible(await body.findByText("Raw data"));
		await expectNoPageOverflow();
	},
});
