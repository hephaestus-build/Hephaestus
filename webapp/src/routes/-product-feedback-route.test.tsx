import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import type {
	FeedbackReceipt,
	FeedbackRequest,
	MyProductFeedback,
	ProductFeedbackSharing,
} from "@/api/types.gen";
import { zFeedbackRequest } from "@/api/zod.gen";
import type { Wire } from "@/lib/dates";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { openFeedbackForm } from "@/test/open-feedback-form";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
} from "@/test/router-harness";

/** The person's button at the foot of the sidebar. */
const ACCOUNT = { name: /^The Octocat/u };

beforeAll(async () => {
	await loadRouteCode("/product-feedback", "/w/acme/work?view=yours", "/about");
	await import("@/routes/-ProductFeedbackComposer");
}, ROUTE_RENDER_WAIT.timeout);

describe("product feedback sent from a workspace page", () => {
	let sent: FeedbackRequest[];

	beforeEach(() => {
		sent = [];
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { displayName: "Acme" })]),
			),
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("MEMBER")),
			),
			http.post("*/workspaces/acme/product-feedback", async ({ request }) => {
				sent.push(zFeedbackRequest.parse(await request.json()));
				return HttpResponse.json({ id: "r1", route: "ADMINS", state: "SAVED_FOR_ADMINS" });
			}),
		);
	});

	it("attaches the page as its route, without the workspace in the address", async () => {
		const user = userEvent.setup();
		renderRouteAt("/w/acme/work?view=yours&period=quarter");

		await openFeedbackForm(user);
		await user.type(
			await screen.findByRole("textbox", { name: "Your feedback" }, ROUTE_RENDER_WAIT),
			"The list is empty.",
		);
		await user.click(screen.getByRole("button", { name: "Send" }));

		await waitFor(() => expect(sent).toHaveLength(1));
		expect(sent[0]).toMatchObject({
			kind: "FEEDBACK",
			message: "The list is empty.",
			pagePath: "/w/$workspaceSlug/work",
		});
		expect(JSON.stringify(sent[0])).not.toContain("acme");
	});

	it("keeps a draft and its original page context after visiting the sent feedback", async () => {
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=yours");
		await openFeedbackForm(user);
		await user.type(
			await screen.findByRole("textbox", { name: "Your feedback" }),
			"The list jumps.",
		);
		await user.click(screen.getByRole("button", { name: "Close" }));
		await act(async () =>
			router.navigate({ to: "/product-feedback", search: { chromeWorkspace: "acme" } }),
		);
		await screen.findByRole("heading", { name: "Feedback you sent" }, ROUTE_RENDER_WAIT);
		await openFeedbackForm(user);
		const message = await screen.findByRole("textbox", { name: "Your feedback" });
		expect(message).toHaveProperty("value", "The list jumps.");
		const account = screen.getByRole("button", ACCOUNT);
		act(() => account.focus());
		expect(fireEvent.keyDown(account, { key: "Enter", ctrlKey: true })).toBe(true);
		await user.click(message);
		expect(fireEvent.keyDown(message, { key: "Enter", ctrlKey: true, isComposing: true })).toBe(
			true,
		);
		expect(fireEvent.keyDown(message, { key: "Enter", ctrlKey: true, keyCode: 229 })).toBe(true);
		await user.keyboard("{Control>}{Enter}{/Control}");
		await waitFor(() => expect(sent).toHaveLength(1));
		expect(sent[0]).toMatchObject({
			kind: "FEEDBACK",
			message: "The list jumps.",
			pagePath: "/w/$workspaceSlug/work",
		});
		await screen.findByText("Report sent");
	});

	it("leaves the page usable while the form is open, and Escape tucks the draft into the corner", async () => {
		const user = userEvent.setup();
		renderRouteAt("/w/acme/work?view=yours");
		await openFeedbackForm(user);
		await user.type(
			await screen.findByRole("textbox", { name: "Your feedback" }),
			"The chart overlaps.",
		);
		await user.click(screen.getByRole("button", ACCOUNT));
		await screen.findByRole("menuitem", { name: /^Send feedback/u });
		await user.keyboard("{Escape}");
		await user.click(screen.getByRole("textbox", { name: "Your feedback" }));
		await user.keyboard("{Escape}");
		await waitFor(() =>
			expect(screen.queryByRole("textbox", { name: "Your feedback" })).toBeNull(),
		);
		await user.click(screen.getByRole("button", { name: "Feedback draft" }));
		const draft = await screen.findByRole("textbox", { name: "Your feedback" });
		expect(draft).toHaveProperty("value", "The chart overlaps.");
	});

	it("brings focus back into the open form with the shortcut", async () => {
		const user = userEvent.setup();
		renderRouteAt("/w/acme/work?view=yours");
		await openFeedbackForm(user);
		const message = await screen.findByRole("textbox", { name: "Your feedback" });
		// Focus leaves the form for the sidebar.
		act(() => {
			screen.getByRole("button", ACCOUNT).focus();
		});
		expect(document.activeElement).not.toBe(message);
		await user.keyboard("{Control>}{Shift>}F{/Shift}{/Control}");
		await waitFor(() => expect(document.activeElement).toBe(message));
	});

	it("opens the form from a link, once, and keeps the page's own address", async () => {
		const { router } = renderRouteAtWithRouter("/w/acme/work?view=yours&sendFeedback=true");

		await screen.findByRole("textbox", { name: "Your feedback" }, ROUTE_RENDER_WAIT);

		await waitFor(() => expect(router.state.location.search).not.toHaveProperty("sendFeedback"));
		expect(router.state.location.search).toMatchObject({ view: "yours" });
	});

	it("opens the form from a link to a page outside a workspace, whose workspaces load slowly", async () => {
		const list = deferred();
		server.use(
			http.get("*/workspaces", async () => {
				await list.promise;
				return HttpResponse.json([workspaceListItem("acme", { displayName: "Acme" })]);
			}),
		);
		const { router } = renderRouteAtWithRouter("/about?sendFeedback=true");
		await screen.findByRole("button", ACCOUNT, ROUTE_RENDER_WAIT);

		list.resolve();

		await screen.findByRole("link", { name: "Work" }, ROUTE_RENDER_WAIT);
		await screen.findByRole("textbox", { name: "Your feedback" });
		expect(router.state.location.href).toBe("/about");
	});

	it("opens the form from anywhere with the shortcut", async () => {
		const user = userEvent.setup();
		renderRouteAt("/w/acme/work?view=yours");
		await screen.findByRole("button", ACCOUNT, ROUTE_RENDER_WAIT);

		await user.keyboard("{Control>}{Shift>}F{/Shift}{/Control}");

		await screen.findByRole("textbox", { name: "Your feedback" });
	});

	it("keeps a failed report recoverable when the form closes during sending", async () => {
		const response = deferred<Response>();
		server.use(http.post("*/workspaces/acme/product-feedback", async () => response.promise));
		const user = userEvent.setup();
		renderRouteAt("/w/acme/work?view=yours");
		await openFeedbackForm(user);
		await user.type(
			await screen.findByRole("textbox", { name: "Your feedback" }),
			"Keep this draft",
		);
		await user.click(screen.getByRole("button", { name: "Send" }));
		await screen.findByRole("button", { name: "Sending…" });
		await user.click(screen.getByRole("button", { name: "Close" }));
		response.resolve(HttpResponse.json({ status: 503 }, { status: 503 }));
		await screen.findByText("We could not confirm receipt");
		await user.click(screen.getByRole("button", { name: "Open draft" }));
		const draft = await screen.findByRole("textbox", { name: "Your feedback" });
		expect(draft).toHaveProperty("value", "Keep this draft");
	});
});

/** Far enough ahead that the hold is still running whenever the suite runs. */
const HOLD_ENDS = "2999-01-01T00:00:00.000Z";

async function composeFeedback(user: ReturnType<typeof userEvent.setup>) {
	renderRouteAt("/w/acme/work?view=yours");
	await openFeedbackForm(user);
	await user.type(
		await screen.findByRole("textbox", { name: "Your feedback" }, ROUTE_RENDER_WAIT),
		"Pin a practice.",
	);
}

describe("product feedback that can become a public GitHub issue", () => {
	const REPOSITORY = "hephaestus-build/Hephaestus";
	const REPORT_ID = "b1b1b1b1-0000-0000-0000-000000000001";
	let sent: FeedbackRequest[];
	let sharingWrites: unknown[];
	let keptPrivate: string[];

	function heldReport(overrides: Partial<Wire<MyProductFeedback>> = {}) {
		return {
			id: REPORT_ID,
			kind: "FEEDBACK",
			message: "Pin a practice.",
			createdAt: "2026-09-11T09:00:00.000Z",
			state: "HELD",
			route: "PUBLIC",
			visibility: "CAN_BECOME_PUBLIC",
			filedAfter: HOLD_ENDS,
			draftTitle: "Pin practices to the top of the page",
			draftDescription: "Let people pin the practices they work on.",
			allowPublic: true,
			canKeepPrivate: true,
			canEdit: true,
			canMakePrivate: false,
			canAllowPublic: false,
			waitingForModel: false,
			heldBySilentMode: false,
			...overrides,
		} satisfies Wire<MyProductFeedback>;
	}

	function privateReport() {
		return heldReport({
			state: "DRAFTING",
			route: "PRIVATE",
			visibility: "PRIVATE",
			reason: "opted out",
			filedAfter: undefined,
			draftTitle: undefined,
			draftDescription: undefined,
			allowPublic: false,
			canKeepPrivate: false,
			canEdit: false,
		});
	}

	function mockSharing(sharing: Wire<ProductFeedbackSharing>) {
		let currentReport = heldReport();
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme", { displayName: "Acme" })]),
			),
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("MEMBER")),
			),
			http.get("*/product-feedback/sharing", () => HttpResponse.json(sharing)),
			http.put("*/product-feedback/sharing", async ({ request }) => {
				sharingWrites.push(await request.json());
				return HttpResponse.json(sharing);
			}),
			http.post("*/workspaces/acme/product-feedback", async ({ request }) => {
				const body = zFeedbackRequest.parse(await request.json());
				sent.push(body);
				currentReport = body.share === true ? heldReport() : privateReport();
				return HttpResponse.json({
					id: REPORT_ID,
					route: body.share === true ? "PUBLIC" : "PRIVATE",
					state: "DRAFTING",
					filedAfter: body.share === true ? HOLD_ENDS : undefined,
				} satisfies Wire<FeedbackReceipt>);
			}),
			http.get("*/product-feedback/mine", () => HttpResponse.json([currentReport])),
			http.post(`*/product-feedback/${REPORT_ID}/keep-private`, () => {
				keptPrivate.push(REPORT_ID);
				currentReport = privateReport();
				return HttpResponse.json(currentReport);
			}),
		);
	}

	beforeEach(() => {
		sent = [];
		sharingWrites = [];
		keptPrivate = [];
	});

	it("sends a first report at once, as a private one, and says where it went", async () => {
		mockSharing({ filesToGitHub: true, publicRepository: REPOSITORY, mention: false });
		const user = userEvent.setup();
		await composeFeedback(user);

		const box = await screen.findByRole("checkbox", { name: "Post as a public GitHub issue" });
		expect(box.getAttribute("aria-checked")).toBe("false");
		await user.click(screen.getByRole("button", { name: "Send" }));

		await waitFor(() => expect(sent).toHaveLength(1));
		expect(sent[0]).toMatchObject({ kind: "FEEDBACK", message: "Pin a practice.", share: false });
		await screen.findByText("Report sent");
		await screen.findByText(
			"Your report will become a private GitHub issue for the Hephaestus maintainers. To request a public issue, open “Feedback you sent”.",
		);
		expect(screen.queryByRole("dialog")).toBeNull();
	});

	it("files a ticked report publicly, and its receipt leads to the report's actions", async () => {
		mockSharing({ filesToGitHub: true, publicRepository: REPOSITORY, mention: false });
		const user = userEvent.setup();
		await composeFeedback(user);

		await user.click(
			await screen.findByRole("checkbox", { name: "Post as a public GitHub issue" }),
		);
		await user.click(screen.getByRole("button", { name: "Send" }));

		await waitFor(() => expect(sent).toHaveLength(1));
		expect(sent[0]).toMatchObject({ share: true });
		await screen.findByText(
			"Your report is saved. It can become a public GitHub issue after the checks pass.",
		);
		await user.click(screen.getByRole("button", { name: "View" }));
		await screen.findByRole("heading", { name: "Feedback you sent" }, ROUTE_RENDER_WAIT);
		await user.click(await screen.findByRole("button", { name: "Keep private" }));
		await screen.findByText("Report kept private");
		await screen.findByText("It is not marked public, so it stays private.");
		expect(keptPrivate).toStrictEqual([REPORT_ID]);
	});

	it("turns the remembered choice off for this report only", async () => {
		mockSharing({
			filesToGitHub: true,
			publicRepository: REPOSITORY,
			allowPublic: true,
			mention: false,
		});
		const user = userEvent.setup();
		await composeFeedback(user);

		const toggle = await screen.findByRole("checkbox", { name: "Post as a public GitHub issue" });
		expect(toggle.getAttribute("aria-checked")).toBe("true");
		await user.click(toggle);
		await user.click(screen.getByRole("button", { name: "Send" }));

		await waitFor(() => expect(sent).toHaveLength(1));
		expect(sent[0]).toMatchObject({ share: false });
		// The remembered choice is not changed by one report.
		expect(sharingWrites).toStrictEqual([]);
		await screen.findByText(
			"Your report will become a private GitHub issue for the Hephaestus maintainers. To request a public issue, open “Feedback you sent”.",
		);
	});

	it("offers no box and keeps the report private without a public repository", async () => {
		mockSharing({ filesToGitHub: false, mention: false });
		const user = userEvent.setup();
		await composeFeedback(user);
		await user.click(screen.getByRole("button", { name: "Send" }));

		await waitFor(() => expect(sent).toHaveLength(1));
		expect(sent[0]).toMatchObject({ share: false });
		expect(screen.queryByRole("checkbox")).toBeNull();
	});
});
