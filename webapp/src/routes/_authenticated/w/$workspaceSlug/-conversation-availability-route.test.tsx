import { act, screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { beforeAll, expect, it } from "vitest";

import type { WorkspaceOnboarding } from "@/api/types.gen";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { memberSetupOptions } from "@/modules/organizations/membership/member-setup-cache";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

beforeAll(async () => {
	await loadRouteCode("/w/acme/conversation", "/w/acme/people");
}, ROUTE_RENDER_WAIT.timeout);

/** Mentoring stays in the sidebar without the conversation, and then opens another of its tabs. */
function mentoringAddress() {
	return screen.getByRole("link", { name: "Mentoring" }).getAttribute("href");
}

it("keeps an existing conversation readable under No AI and restores its composer after opting in", async () => {
	let preference: WorkspaceOnboarding = {
		...workspaceOnboarding(),
		aiChoice: "NO_AI",
		conversationRefusal: "NO_AI",
	};
	const conversation = new ConversationFake();
	conversation.add({ kind: "ANSWER", text: "Earlier guidance remains readable." });
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/workspaces/acme/onboarding/me", () => HttpResponse.json(preference)),
		...conversation.handlers(),
	);
	const { queryClient } = renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByText("Earlier guidance remains readable.", {}, ROUTE_RENDER_WAIT);
	await screen.findByRole("heading", { name: "Ask Hephaestus is off for you" });
	// This workspace reviews no practices, so the notice sends nobody to feedback.
	screen.getByText(
		/Practice reviews are off in this workspace, so Mentoring has no Feedback tab here\./u,
	);
	expect(screen.getByRole("link", { name: "Change your AI choice" }).getAttribute("href")).toBe(
		"/w/acme/onboarding?returnTo=/w/acme/conversation",
	);
	expect(screen.queryByRole("textbox")).toBeNull();

	// The server now answers with the new choice too, so a refetch cannot undo the opt-in.
	preference = {
		...workspaceOnboarding(),
		aiChoice: "IN_HOUSE_ONLY",
		aiOptions: [
			{ choice: "IN_HOUSE_ONLY", conversationReady: true, practiceReviewsReady: true, models: [] },
		],
	};
	await act(async () => {
		queryClient.setQueryData<WorkspaceOnboarding>(memberSetupOptions("acme").queryKey, preference);
	});
	await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("heading", { name: "Ask Hephaestus is off for you" })).toBeNull();
});

it("names the saved choice when no conversation model is set up for it", async () => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/workspaces/acme/onboarding/me", () =>
			HttpResponse.json({
				...workspaceOnboarding(),
				aiChoice: "CLOUD",
				conversationRefusal: "UNAVAILABLE",
				aiOptions: [
					{ choice: "CLOUD", conversationReady: false, practiceReviewsReady: true, models: [] },
					{
						choice: "IN_HOUSE_ONLY",
						conversationReady: true,
						practiceReviewsReady: true,
						models: [],
					},
				],
			}),
		),
		...new ConversationFake().handlers(),
	);
	const { queryClient } = renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByRole(
		"heading",
		{ name: "Ask Hephaestus is not set up for your AI choice yet" },
		ROUTE_RENDER_WAIT,
	);
	expect(screen.getByText("Cloud", { selector: "em" }).parentElement?.textContent).toBe(
		"No conversation model is set up for Cloud in this workspace. Hephaestus keeps your choice. You can change it or ask a workspace admin to set up a model.",
	);
	expect(screen.getByRole("link", { name: "Change your AI choice" }).getAttribute("href")).toBe(
		"/w/acme/onboarding?returnTo=/w/acme/conversation",
	);
	// The empty conversation under the notice adds no second empty state: the notice says it all.
	await waitFor(() => expect(queryClient.isFetching()).toBe(0));
	expect(screen.queryByText("No messages yet")).toBeNull();
});

it("does not blame a missing model when the saved choice has one and Hephaestus still cannot answer", async () => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/workspaces/acme/onboarding/me", () =>
			HttpResponse.json({
				...workspaceOnboarding(),
				aiChoice: "IN_HOUSE_ONLY",
				conversationRefusal: "UNAVAILABLE",
				aiOptions: [
					{
						choice: "IN_HOUSE_ONLY",
						conversationReady: true,
						practiceReviewsReady: true,
						models: [],
					},
				],
			} satisfies WorkspaceOnboarding),
		),
		...new ConversationFake().handlers(),
	);
	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByRole(
		"heading",
		{ name: "Hephaestus cannot answer right now" },
		ROUTE_RENDER_WAIT,
	);
	expect(screen.queryByText(/No conversation model/u)).toBeNull();
	expect(screen.queryByRole("link", { name: "Change your AI choice" })).toBeNull();
	expect(screen.queryByRole("textbox")).toBeNull();
});

it("says Hephaestus is not set up, and offers no choice to change, to a member without a choice whom no model serves", async () => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/workspaces/acme/onboarding/me", () =>
			HttpResponse.json({
				...workspaceOnboarding(),
				conversationRefusal: "UNAVAILABLE",
				aiOptions: [
					{ choice: "CLOUD", conversationReady: false, practiceReviewsReady: true, models: [] },
					{
						choice: "IN_HOUSE_ONLY",
						conversationReady: false,
						practiceReviewsReady: false,
						models: [],
					},
				],
			}),
		),
		...new ConversationFake().handlers(),
	);
	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByRole(
		"heading",
		{ name: "Ask Hephaestus is not set up in this workspace yet" },
		ROUTE_RENDER_WAIT,
	);
	expect(screen.queryByRole("link", { name: /^(?:Change|Make) your AI choice$/u })).toBeNull();
	expect(screen.queryByRole("textbox")).toBeNull();
});

it("opens Hephaestus for a member whose account carries no feature flags", async () => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		// Hephaestus follows the workspace and the member's AI choice, not an account flag.
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/workspaces/acme/onboarding/me", () =>
			HttpResponse.json({
				...workspaceOnboarding(),
				aiChoice: "IN_HOUSE_ONLY",
				aiOptions: [
					{
						choice: "IN_HOUSE_ONLY",
						conversationReady: true,
						practiceReviewsReady: true,
						models: [],
					},
				],
			}),
		),
		...new ConversationFake().handlers(),
	);
	const { router } = renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT);
	expect(router.state.location.pathname).toBe("/w/acme/conversation");
});

it("offers Hephaestus to a member who has not chosen, whom the workspace's undeclared model serves", async () => {
	// The server answers such a member from the undeclared slot, which `aiOptions` does not list, and
	// sends no refusal; the page follows the refusal, not the declared options.
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/workspaces/acme/onboarding/me", () =>
			HttpResponse.json({
				...workspaceOnboarding(),
				aiOptions: [
					{
						choice: "IN_HOUSE_ONLY",
						conversationReady: false,
						practiceReviewsReady: false,
						models: [],
					},
					{ choice: "CLOUD", conversationReady: false, practiceReviewsReady: false, models: [] },
				],
			} satisfies WorkspaceOnboarding),
		),
		...new ConversationFake().handlers(),
	);
	renderRouteAtWithRouter("/w/acme/conversation");
	await screen.findByRole("textbox", { name: "Message Hephaestus" }, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("Ask Hephaestus is not set up in this workspace yet")).toBeNull();
});

it("lists Hephaestus in the navigation for a member who has not chosen", async () => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/workspaces/acme/onboarding/me", () => HttpResponse.json(workspaceOnboarding())),
	);
	renderRouteAtWithRouter("/w/acme/people");
	await waitFor(() => expect(mentoringAddress()).toBe("/w/acme/conversation"), ROUTE_RENDER_WAIT);
});

it("keeps Hephaestus out of the navigation for a reader who is not a member", async () => {
	let membershipAnswered = false;
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		// The server answers `members/me` only for a member of the workspace.
		http.get("*/workspaces/acme/members/me", () => {
			membershipAnswered = true;
			return HttpResponse.json({ status: 400 }, { status: 400 });
		}),
		http.get("*/workspaces/acme/onboarding/me", () =>
			HttpResponse.json({ status: 403 }, { status: 403 }),
		),
	);
	renderRouteAtWithRouter("/w/acme/people");
	await screen.findByRole("heading", { name: "People" }, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(membershipAnswered).toBe(true), ROUTE_RENDER_WAIT);
	expect(mentoringAddress()).toBe("/our-work?chromeWorkspace=acme");
});

// The server names one reason only, and the stop comes before the choice.
it.each(["NO_AI", "PAUSED", "OFF"] as const)(
	"opens Mentoring on Feedback for a member who chose No AI (refusal: %s)",
	async (conversationRefusal) => {
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { practicesEnabled: true })]),
			),
			http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
			http.get("*/workspaces/acme/onboarding/me", () =>
				HttpResponse.json({
					...workspaceOnboarding(),
					aiChoice: "NO_AI",
					conversationRefusal,
					aiOptions: [
						{
							choice: "IN_HOUSE_ONLY",
							conversationReady: true,
							practiceReviewsReady: false,
							models: [],
						},
					],
				}),
			),
		);
		renderRouteAtWithRouter("/w/acme/people");
		await waitFor(() => expect(mentoringAddress()).toBe("/w/acme/feedback"), ROUTE_RENDER_WAIT);
	},
);

it("keeps Hephaestus out of the navigation of a workspace where only practice reviews have a model", async () => {
	const ready: WorkspaceOnboarding = {
		...workspaceOnboarding(),
		aiChoice: "CLOUD",
		aiOptions: [
			{ choice: "CLOUD", conversationReady: true, practiceReviewsReady: true, models: [] },
		],
	};
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme"), workspaceListItem("other", { id: 2 })]),
		),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("MEMBER")),
		),
		http.get("*/workspaces/acme/onboarding/me", () => HttpResponse.json(ready)),
		http.get("*/workspaces/other/onboarding/me", () =>
			HttpResponse.json({
				...ready,
				conversationRefusal: "UNAVAILABLE",
				aiOptions: [
					{ choice: "CLOUD", conversationReady: false, practiceReviewsReady: true, models: [] },
				],
			}),
		),
	);
	const { router, queryClient } = renderRouteAtWithRouter("/w/acme/people");
	await waitFor(() => expect(mentoringAddress()).toBe("/w/acme/conversation"), ROUTE_RENDER_WAIT);

	await act(async () => {
		await router.navigate({ to: "/w/$workspaceSlug/people", params: { workspaceSlug: "other" } });
	});
	await waitFor(
		() =>
			expect(queryClient.getQueryState(memberSetupOptions("other").queryKey)?.status).toBe(
				"success",
			),
		ROUTE_RENDER_WAIT,
	);
	expect(mentoringAddress()).toBe("/our-work?chromeWorkspace=other");
});
