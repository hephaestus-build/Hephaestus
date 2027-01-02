import { noop } from "@tanstack/react-query";
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import type { FirstLoginConsent } from "@/api/types.gen";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { consentOutstanding } from "@/mocks/handlers";
import { server } from "@/mocks/server";
import { WORDING_VERSION } from "@/modules/accounts/privacy/consent-wording-version";
import { deferred } from "@/test/async";
import { ROUTE_RENDER_WAIT, renderRouteAtWithRouter, loadRouteCode } from "@/test/router-harness";

beforeAll(
	async () => loadRouteCode("/", "/consent", "/about", "/settings"),
	ROUTE_RENDER_WAIT.timeout,
);

const notice = {
	completed: false,
	noticeVersion: WORDING_VERSION,
	participateInResearch: false,
	researchOrganization: "AET",
};

function showNotice(onComplete: (body: FirstLoginConsent) => void) {
	server.use(
		http.get("*/user/consent", () => HttpResponse.json(notice)),
		http.put<never, FirstLoginConsent>("*/user/consent", async ({ request }) => {
			onComplete(await request.json());
			return HttpResponse.json({ ...notice, completed: true });
		}),
	);
}

describe("first-login consent route", () => {
	it("records an explicit research refusal and resumes the requested page", async () => {
		let submitted: FirstLoginConsent | undefined;
		showNotice((body) => {
			submitted = body;
		});
		const { router } = renderRouteAtWithRouter("/consent?returnTo=%2Fabout");

		await screen.findByRole("heading", { name: "Get set up" }, ROUTE_RENDER_WAIT);

		await userEvent.click(screen.getByRole("checkbox", { name: /terms of use/iu }));
		await userEvent.click(screen.getByRole("radio", { name: /keep my data out of research/u }));
		fireEvent.click(screen.getByRole("button", { name: "Save and continue" }));

		await waitFor(() =>
			expect(submitted).toStrictEqual({
				noticeVersion: notice.noticeVersion,
				participateInResearch: false,
				researchOrganization: notice.researchOrganization,
				termsAccepted: true,
			}),
		);
		await waitFor(() => expect(router.state.location.pathname).toBe("/about"));
	});

	it("moves focus into the next page when a save by keyboard ends the setup", async () => {
		// The answer names no research organization. The page then replaces the pressed button before it
		// leaves, so focus is on the main content that the next page removes.
		server.use(
			http.get("*/user/consent", () => HttpResponse.json(notice)),
			http.put("*/user/consent", () =>
				HttpResponse.json({ ...notice, completed: true, researchOrganization: undefined }),
			),
		);
		const { router } = renderRouteAtWithRouter("/consent?returnTo=%2Fabout");
		await screen.findByRole("heading", { name: "Get set up" }, ROUTE_RENDER_WAIT);
		await userEvent.click(screen.getByRole("checkbox", { name: /terms of use/iu }));
		await userEvent.click(screen.getByRole("radio", { name: /keep my data out of research/u }));
		screen.getByRole("button", { name: "Save and continue" }).focus();
		await userEvent.keyboard("{Enter}");

		await waitFor(() => expect(router.state.location.pathname).toBe("/about"));
		await waitFor(() => {
			expect(screen.queryByRole("heading", { name: "Get set up" })).toBeNull();
			expect(document.activeElement).toBe(screen.getByRole("main"));
		});
	});

	it("records an affirmative research choice", async () => {
		let submitted: FirstLoginConsent | undefined;
		showNotice((body) => {
			submitted = body;
		});
		renderRouteAtWithRouter("/consent");

		await screen.findByRole("heading", { name: "Get set up" }, ROUTE_RENDER_WAIT);
		await userEvent.click(screen.getByRole("checkbox", { name: /terms of use/iu }));
		await userEvent.click(screen.getByRole("radio", { name: /Yes, allow research use/u }));
		fireEvent.click(screen.getByRole("button", { name: "Save and continue" }));

		await waitFor(() =>
			expect(submitted).toStrictEqual({
				noticeVersion: notice.noticeVersion,
				participateInResearch: true,
				researchOrganization: notice.researchOrganization,
				termsAccepted: true,
			}),
		);
	});
});

describe("after the notice is answered", () => {
	it("opens the protected page it was asked for, without asking again", async () => {
		server.use(
			...consentOutstanding,
			http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		);
		showNotice(noop);
		const { router } = renderRouteAtWithRouter("/consent?returnTo=%2Fsettings");

		await screen.findByRole("heading", { name: "Get set up" }, ROUTE_RENDER_WAIT);
		await userEvent.click(screen.getByRole("checkbox", { name: /terms of use/iu }));
		await userEvent.click(screen.getByRole("radio", { name: /keep my data out of research/u }));
		fireEvent.click(screen.getByRole("button", { name: "Save and continue" }));

		await waitFor(
			() => expect(router.state.location.pathname).toBe("/settings"),
			ROUTE_RENDER_WAIT,
		);
	});
});

describe("a notice answered elsewhere", () => {
	it("opens the protected page when the notice reads as answered", async () => {
		server.use(
			http.get("*/user/consent", () => HttpResponse.json({ ...notice, completed: true })),
			http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
			...consentOutstanding,
		);
		const { router } = renderRouteAtWithRouter("/consent?returnTo=%2Fsettings");

		await waitFor(
			() => expect(router.state.location.pathname).toBe("/settings"),
			ROUTE_RENDER_WAIT,
		);
		const elapsed = deferred();
		// oxlint-disable-next-line no-restricted-globals -- proves that the page stays; no event marks a redirect that does not come
		setTimeout(elapsed.resolve, 200);
		await elapsed.promise;
		expect(router.state.location.pathname).toBe("/settings");
	});

	it("opens the protected page when a retry finds the notice answered", async () => {
		server.use(
			http.get("*/user/consent", () => new HttpResponse(null, { status: 503 })),
			http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
			...consentOutstanding,
		);
		const { router } = renderRouteAtWithRouter("/consent?returnTo=%2Fsettings");
		await within(await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT)).findByRole(
			"alert",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		server.use(http.get("*/user/consent", () => HttpResponse.json({ ...notice, completed: true })));
		await userEvent.click(screen.getByRole("button", { name: "Retry" }));

		await waitFor(
			() => expect(router.state.location.pathname).toBe("/settings"),
			ROUTE_RENDER_WAIT,
		);
		const elapsed2 = deferred();
		// oxlint-disable-next-line no-restricted-globals -- proves that the page stays; no event marks a redirect that does not come
		setTimeout(elapsed2.resolve, 200);
		await elapsed2.promise;
		expect(router.state.location.pathname).toBe("/settings");
	});
});

describe("consent recovery", () => {
	it("offers retry after a failed notice fetch without loading protected data", async () => {
		let protectedReads = 0;
		server.use(
			http.get("*/user/consent", () => new HttpResponse(null, { status: 503 })),
			http.get("*/workspaces", () => {
				protectedReads += 1;
				return HttpResponse.json([]);
			}),
			...consentOutstanding,
		);
		renderRouteAtWithRouter("/");
		const main = await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT);
		const alert = await within(main).findByRole("alert", undefined, ROUTE_RENDER_WAIT);
		expect(protectedReads).toBe(0);
		server.use(http.get("*/user/consent", () => HttpResponse.json(notice)));
		await userEvent.click(within(alert).getByRole("button", { name: "Retry" }));
		await screen.findByRole("checkbox", { name: /terms of use/iu });
	});

	it("returns to the intended destination when retry discovers onboarding was already completed", async () => {
		server.use(http.get("*/user/consent", () => new HttpResponse(null, { status: 503 })));
		const { router } = renderRouteAtWithRouter("/consent?returnTo=%2Fabout");
		await within(await screen.findByRole("main", undefined, ROUTE_RENDER_WAIT)).findByRole(
			"alert",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		server.use(http.get("*/user/consent", () => HttpResponse.json({ ...notice, completed: true })));
		await userEvent.click(screen.getByRole("button", { name: "Retry" }));
		await waitFor(() => expect(router.state.location.pathname).toBe("/about"));
	});

	it("keeps the answers editable after a failed save", async () => {
		server.use(
			http.get("*/user/consent", () => HttpResponse.json(notice)),
			http.put("*/user/consent", () => new HttpResponse(null, { status: 503 })),
		);
		renderRouteAtWithRouter("/consent");
		await userEvent.click(
			await screen.findByRole("checkbox", { name: /terms of use/iu }, ROUTE_RENDER_WAIT),
		);
		await userEvent.click(screen.getByRole("radio", { name: /keep my data out of research/u }));
		fireEvent.click(screen.getByRole("button", { name: "Save and continue" }));
		await within(screen.getByRole("main")).findByRole("alert");

		// A failed write is the server's problem, not the reader's: nothing they chose is undone, and
		// the same answers can be sent again.
		expect(
			screen.getByRole("checkbox", { name: /terms of use/iu }).getAttribute("aria-checked"),
		).toBe("true");
		expect(
			screen
				.getByRole("radio", { name: /keep my data out of research/u })
				.getAttribute("aria-checked"),
		).toBe("true");
		await waitFor(() =>
			expect(
				screen.getByRole<HTMLButtonElement>("button", { name: "Save and continue" }).disabled,
			).toBe(false),
		);
	});

	it("stops offering the form when a rejected save reveals a newer notice version", async () => {
		let wording: string = WORDING_VERSION;
		server.use(
			http.get("*/user/consent", () => HttpResponse.json({ ...notice, noticeVersion: wording })),
			http.put("*/user/consent", () => {
				wording = "next-wording";
				return new HttpResponse(null, { status: 409 });
			}),
		);
		renderRouteAtWithRouter("/consent");
		await userEvent.click(
			await screen.findByRole("checkbox", { name: /terms of use/iu }, ROUTE_RENDER_WAIT),
		);
		await userEvent.click(screen.getByRole("radio", { name: /Yes, allow research use/u }));
		const regions = screen.getAllByRole("status");
		fireEvent.click(screen.getByRole("button", { name: "Save and continue" }));

		// The wording is in this bundle, so once the server has moved on there is nothing here the
		// account could truthfully accept: only a document load can bring the new words in.
		const reload = await screen.findByRole("button", { name: "Reload" });
		expect(regions).toContain(reload.closest('[role="status"]'));
		expect(screen.queryByRole("button", { name: "Save and continue" })).toBeNull();
		expect(screen.queryByRole("checkbox", { name: /terms of use/iu })).toBeNull();
	});

	it("discards the research answer when the question changes to another organisation", async () => {
		let organization = "AET";
		server.use(
			http.get("*/user/consent", () =>
				HttpResponse.json({ ...notice, researchOrganization: organization }),
			),
			http.put("*/user/consent", () => {
				organization = "Another lab";
				return new HttpResponse(null, { status: 409 });
			}),
		);
		renderRouteAtWithRouter("/consent");
		await userEvent.click(
			await screen.findByRole("checkbox", { name: /terms of use/iu }, ROUTE_RENDER_WAIT),
		);
		await userEvent.click(screen.getByRole("radio", { name: /Yes, allow research use/u }));
		fireEvent.click(screen.getByRole("button", { name: "Save and continue" }));

		// The question named someone else now, so neither the acceptance nor the answer may stand.
		await screen.findByText(/Another lab, may use your data for research/u);
		// The radio is a `<button role="radio">`, so its state is the ARIA attribute, not `checked`.
		expect(
			screen.getByRole("radio", { name: /Yes, allow research use/u }).getAttribute("aria-checked"),
		).toBe("false");
		expect(
			screen.getByRole<HTMLButtonElement>("button", { name: "Save and continue" }).disabled,
		).toBe(true);
	});

	it("omits the research answer when the instance names no research organisation", async () => {
		let submitted: FirstLoginConsent | undefined;
		const solo = { ...notice, researchOrganization: undefined };
		server.use(
			http.get("*/user/consent", () => HttpResponse.json(solo)),
			http.put<never, FirstLoginConsent>("*/user/consent", async ({ request }) => {
				submitted = await request.json();
				return HttpResponse.json({ ...solo, completed: true });
			}),
		);
		renderRouteAtWithRouter("/consent");
		await userEvent.click(
			await screen.findByRole("checkbox", { name: /terms of use/iu }, ROUTE_RENDER_WAIT),
		);
		expect(screen.queryByRole("radiogroup")).toBeNull();
		fireEvent.click(screen.getByRole("button", { name: "Save and continue" }));

		await waitFor(() =>
			expect(submitted).toStrictEqual({ noticeVersion: WORDING_VERSION, termsAccepted: true }),
		);
	});
});
