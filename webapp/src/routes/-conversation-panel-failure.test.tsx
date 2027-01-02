import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { useState } from "react";
import { beforeAll, assert, expect, it, onTestFinished, vi } from "vitest";
import type { MainConversationContainerProps } from "@/areas/mentoring/conversations/MainConversationContainer";
import { openSubject } from "@/areas/mentoring/conversations/question-subject";
import { openConversationPanel } from "@/test/open-conversation-panel";

import type { WorkspaceOnboarding } from "@/api/types.gen";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { ConversationFake } from "@/test/conversation-server";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";

beforeAll(async () => {
	await loadRouteCode("/w/acme/people");
}, ROUTE_RENDER_WAIT.timeout);

const failure = vi.hoisted(() => ({ always: true }));
vi.mock("@/areas/mentoring/conversations/MainConversationContainer", () => ({
	MainConversationContainer: ({ subject, threadActions }: MainConversationContainerProps) => {
		if (failure.always) {
			throw new Error("Conversation failed");
		}
		const thread = threadActions("test-thread");
		return (
			<>
				{subject && (
					<button type="button" onClick={subject.onRemove}>
						Do not ask about {subject.label}
					</button>
				)}
				<button type="button" onClick={"onRead" in thread ? thread.onRead : undefined}>
					Read replies
				</button>
			</>
		);
	},
}));
vi.mock("@/areas/mentoring/conversations/ThreadConversationContainer", () => ({
	ThreadConversationContainer: ({ parentEntryId }: { parentEntryId: string }) => {
		const [failed, setFailed] = useState(false);
		if (failed) {
			throw new Error("Thread failed");
		}
		return (
			<button type="button" onClick={() => setFailed(true)}>
				Fail {parentEntryId}
			</button>
		);
	},
}));

/**
 * The toast must still be there after its exit transition would have finished.
 */
async function toastSaying(text: string): Promise<HTMLElement> {
	await screen.findByText(text, undefined, ROUTE_RENDER_WAIT);
	const elapsed = deferred();
	// oxlint-disable-next-line no-restricted-globals -- the toast must outlive the frames in which a dismissed toast would leave
	setTimeout(elapsed.resolve, 500);
	await act(async () => elapsed.promise);
	const toast = screen.getByText(text).closest<HTMLElement>("[data-slot=toast]");
	assert(toast !== null, `"${text}" is not in a toast.`);
	expect(toast.dataset.endingStyle).toBeUndefined();
	return toast;
}

function mountConversation(alwaysFail: boolean) {
	failure.always = alwaysFail;
	const ready: WorkspaceOnboarding = {
		...workspaceOnboarding(),
		aiOptions: [
			{ choice: "CLOUD", conversationReady: true, practiceReviewsReady: false, models: [] },
		],
	};
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/:workspaceSlug/members/me", () => HttpResponse.json(ownMembership())),
		http.get("*/workspaces/:workspaceSlug/onboarding/me", () => HttpResponse.json(ready)),
		...new ConversationFake("acme").handlers(),
	);
	return renderRouteAtWithRouter("/w/acme/people");
}

it("retains the open thread and a removed subject across Retry", async () => {
	const user = userEvent.setup();
	mountConversation(false);
	const close = openSubject("acme", { about: { itemId: "18" }, label: "#18" });
	onTestFinished(close);
	await openConversationPanel(user);
	await user.click(await screen.findByRole("button", { name: "Do not ask about #18" }));
	await user.click(screen.getByRole("button", { name: "Read replies" }));
	await user.click(await screen.findByRole("button", { name: "Fail test-thread" }));
	const error = await screen.findByRole("listitem", { name: "We could not open Ask Hephaestus." });
	await user.click(within(error).getByRole("button", { name: "Retry" }));
	await screen.findByRole("button", { name: "Fail test-thread" });
	await user.click(screen.getByRole("button", { name: "Back to the conversation" }));
	await screen.findByRole("button", { name: "Read replies" });
	expect(screen.queryByRole("button", { name: "Do not ask about #18" })).toBeNull();
	await waitFor(() =>
		expect(document.activeElement).toBe(screen.getByRole("heading", { name: /^Ask Hephaestus/u })),
	);
});

it("removes the retry action when its workspace leaves", async () => {
	const user = userEvent.setup();
	const view = mountConversation(true);
	await openConversationPanel(user);
	await screen.findByRole("listitem", { name: "We could not open Ask Hephaestus." });
	await act(async () => view.router.navigate({ href: "/settings" }));
	await waitFor(() => expect(screen.queryByText("We could not open Ask Hephaestus.")).toBeNull());
});

it("retries the panel and offers a reload if the same draft still cannot open", async () => {
	const user = userEvent.setup();
	mountConversation(true);
	await openConversationPanel(user);
	const first = await toastSaying("We could not open Ask Hephaestus.");
	within(first).getByRole("button", { name: "Close message" });
	// The page under it still works.
	screen.getByRole("heading", { name: "People" });

	// Retry opens the same draft again.
	await user.click(within(first).getByRole("button", { name: "Retry" }));

	await waitFor(() => expect(screen.queryByText("We could not open Ask Hephaestus.")).toBeNull());

	const again = await toastSaying("Ask Hephaestus still could not open.");
	within(again).getByRole("button", { name: "Reload page" });
	expect(within(again).queryByRole("button", { name: "Retry" })).toBeNull();
});
