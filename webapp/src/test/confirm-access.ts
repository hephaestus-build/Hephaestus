import { fireEvent, screen, waitFor, within } from "@testing-library/react";

import { expect } from "vitest";

import { ROUTE_RENDER_WAIT } from "@/test/router-harness";

/** Waits for Confirm access and closes it, as a reader who does not sign in again now. */
export async function dismissConfirmAccess() {
	const ask = await screen.findByRole("dialog", { name: "Confirm access" }, ROUTE_RENDER_WAIT);
	fireEvent.click(within(ask).getByRole("button", { name: "Close" }));
	await waitFor(
		() => expect(screen.queryByRole("dialog", { name: "Confirm access" })).toBeNull(),
		ROUTE_RENDER_WAIT,
	);
}
