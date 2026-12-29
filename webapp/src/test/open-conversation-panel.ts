import { screen } from "@testing-library/react";
import type userEvent from "@testing-library/user-event";
import { ROUTE_RENDER_WAIT } from "./router-harness";

export async function openConversationPanel(user: ReturnType<typeof userEvent.setup>) {
	await user.click(
		await screen.findByRole("button", { name: "Search pages and actions" }, ROUTE_RENDER_WAIT),
	);
	await user.click(
		await screen.findByRole("option", { name: "Ask about this page" }, ROUTE_RENDER_WAIT),
	);
}
