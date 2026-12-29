import { screen } from "@testing-library/react";
import type userEvent from "@testing-library/user-event";

import { ROUTE_RENDER_WAIT } from "./router-harness";

/** Send feedback in the account menu, as a person opens it. */
export async function openFeedbackForm(user: ReturnType<typeof userEvent.setup>) {
	await user.click(await screen.findByRole("button", { name: /^The Octocat/u }, ROUTE_RENDER_WAIT));
	await user.click(await screen.findByRole("menuitem", { name: /^Send feedback/u }));
}
