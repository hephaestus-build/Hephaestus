import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeAll, assert, expect, it, vi } from "vitest";

import type { WorkspaceOnboarding } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { mockFeatureFlags } from "@/runtime/feature-flags/testing";
import { deferred } from "@/test/async";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

beforeAll(async () => {
	await loadRouteCode("/w/acme/teams");
}, ROUTE_RENDER_WAIT.timeout);

// The conversation renders only while the panel is open, so this fails the panel the moment the
// developer opens it.
vi.mock("./-ConversationView", () => ({
	MainConversation: () => {
		throw new Error("Hephaestus conversation failed to render");
	},
	ThreadConversation: () => null,
}));

/**
 * The toast that holds this text: the page under it has a Retry of its own. Sonner removes a
 * dismissed toast a few frames late, so the toast must still be there well after those frames.
 */
async function toastSaying(text: string): Promise<HTMLElement> {
	await screen.findByText(text, undefined, ROUTE_RENDER_WAIT);
	const elapsed = deferred();
	// oxlint-disable-next-line no-restricted-globals -- the toast must outlive the frames in which a dismissed toast would leave
	setTimeout(elapsed.resolve, 500);
	await elapsed.promise;
	const toast = screen.getByText(text).closest<HTMLElement>("[data-sonner-toast]");
	assert(toast !== null, `"${text}" is not in a toast.`);
	expect(toast.dataset.removed).not.toBe("true");
	return toast;
}

it("offers Retry, then a page load once Retry did not help, and goes when Hephaestus is back", async () => {
	const user = userEvent.setup();
	const ready: WorkspaceOnboarding = {
		...workspaceOnboarding(),
		aiOptions: [
			{ choice: "CLOUD", conversationReady: true, practiceReviewsReady: false, models: [] },
		],
	};
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/user/features", () => HttpResponse.json(mockFeatureFlags())),
		http.get("*/workspaces/:workspaceSlug/members/me", () => HttpResponse.json(ownMembership())),
		http.get("*/workspaces/:workspaceSlug/onboarding/me", () => HttpResponse.json(ready)),
		...new ConversationFake("acme").handlers(),
	);
	renderRouteAtWithRouter("/w/acme/teams");
	const openConversation = async () =>
		user.click(await screen.findByRole("button", { name: "Ask Hephaestus" }, ROUTE_RENDER_WAIT));

	await openConversation();
	const first = await toastSaying("We could not open Ask Hephaestus.");
	expect(screen.queryByRole("button", { name: "Ask Hephaestus" })).toBeNull();
	// The page under it still works.
	screen.getByRole("heading", { name: "Teams" });

	// Retry renders the panel again: the header button is back and the message goes.
	await user.click(within(first).getByRole("button", { name: "Retry" }));
	await screen.findByRole("button", { name: "Ask Hephaestus" });
	await waitFor(() => expect(screen.queryByText("We could not open Ask Hephaestus.")).toBeNull());

	// It fails again on open, so the message says Retry ran and offers a page load instead.
	await openConversation();
	const again = await toastSaying("Ask Hephaestus still could not open.");
	within(again).getByRole("button", { name: "Reload page" });
	expect(within(again).queryByRole("button", { name: "Retry" })).toBeNull();
});
