import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { assert, beforeAll, describe, expect, it, onTestFinished, vi } from "vitest";

import {
	awaitingApprovalFeedbackDetail,
	feedbackDetail,
	resultDetail,
	uncertainWriteFeedbackDetail,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import { DELIVERY_POLL_MS } from "@/areas/reviews/hooks/use-feedback-controller";
import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { server } from "@/mocks/server";
import {
	reviewHandlers,
	feedbackCountHandlers,
} from "@/routes/_authenticated/w/$workspaceSlug/admin/practices/reviews/-reviews-server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

beforeAll(
	async () =>
		loadRouteCode("/w/acme/admin/practices/reviews", "/w/acme/admin/practices/reviews/feedback"),
	ROUTE_RENDER_WAIT.timeout,
);

const FEEDBACK_ID = awaitingApprovalFeedbackDetail.id;

/** The level opened by its URL over the list it belongs to, as a shared link opens it. */
const FEEDBACK_LEVEL = `/w/acme/admin/practices/reviews/feedback?detail=feedback:${FEEDBACK_ID}`;

/** Approve first has ended, so a row stored in its state is shown with no way to decide it. */
describe("feedback stored while it awaited approval", () => {
	it("shows what it holds and offers no decision", async () => {
		server.use(
			...feedbackCountHandlers(),
			http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/:feedbackId", () =>
				HttpResponse.json(awaitingApprovalFeedbackDetail),
			),
			...reviewHandlers(),
		);
		renderRouteAtWithRouter(FEEDBACK_LEVEL);

		await screen.findAllByText(
			/It waited for a workspace admin to approve it/u,
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByRole("button", { name: "Approve for delivery" })).toBeNull();
		expect(screen.queryByRole("button", { name: "Reject feedback" })).toBeNull();
		expect(screen.queryByRole("button", { name: "Approve after all" })).toBeNull();
	});
});

describe("what feedback is based on", () => {
	it("names each result it was written from, and whether one problem of it or the whole", async () => {
		const detail = feedbackDetail("77777777-6666-6666-6666-666666666666");
		const [basis] = detail.basis;
		assert(basis !== undefined);
		assert(basis.problemId !== null);
		const { summary } = basis.result;
		assert(summary !== null);
		const read = vi.fn(() =>
			HttpResponse.json({
				...resultDetail(basis.resultId),
				evidenceHidden: true,
				evidence: null,
				problems: [],
			}),
		);
		server.use(
			http.get(`*/workspaces/:workspaceSlug/practices/reviews/results/${basis.resultId}`, read),
			...feedbackCountHandlers(),
			http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/:feedbackId", () =>
				HttpResponse.json(detail),
			),
			...reviewHandlers(),
		);
		const { router } = renderRouteAtWithRouter(
			`/w/acme/admin/practices/reviews/feedback?detail=feedback:${detail.id}`,
		);

		const list = await screen.findByRole("list", { name: "Based on" }, ROUTE_RENDER_WAIT);
		const entries = within(list).getAllByRole("listitem");
		expect(entries).toHaveLength(detail.basis.length);
		const [first] = entries;
		assert(first);
		expect(first.textContent).toContain(
			`${basis.result.practiceName} · One problem of this observation`,
		);
		expect(read).not.toHaveBeenCalled();
		await userEvent.click(within(first).getByRole("button", { name: `Evidence for ${summary}` }));
		await within(first).findByText(/Quoted evidence is hidden/u, undefined, ROUTE_RENDER_WAIT);
		expect(read).toHaveBeenCalledOnce();
		// Each basis opens in the feedback's place: its result, and the problem it rests on.
		const problemLink = within(first).getByRole("link", {
			name: `One problem of this observation: ${summary}`,
		});
		expect(problemLink.getAttribute("href")).toContain(`problem:${basis.problemId}`);
		await userEvent.click(within(first).getByRole("link", { name: summary }));
		await screen.findByRole(
			"dialog",
			{ name: /This observation is withheld because its sources may not be used here/u },
			ROUTE_RENDER_WAIT,
		);
		expect(stackInSearch(router.state.location.search.detail)).toStrictEqual([
			`result:${basis.resultId}`,
		]);
	});

	it("says that personal observations are not listed when the server names none", async () => {
		const detail = {
			...feedbackDetail("77777777-6666-6666-6666-666666666666"),
			basis: [],
			resultCount: 0,
		};
		server.use(
			...feedbackCountHandlers(),
			http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/:feedbackId", () =>
				HttpResponse.json(detail),
			),
			...reviewHandlers(),
		);
		renderRouteAtWithRouter(
			`/w/acme/admin/practices/reviews/feedback?detail=feedback:${detail.id}`,
		);

		await screen.findByText(/No observations listed/u, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("list", { name: "Based on" })).toBeNull();
	});
});

type Phase = "unknown" | "checking" | "found";

/** The unconfirmed comment as the server reports it before, during and after a check. */
function unknownWire(phase: Phase) {
	const found = phase === "found";
	const postedAt = new Date("2026-07-29T08:23:00Z");
	return {
		...uncertainWriteFeedbackDetail,
		state: found ? ("DELIVERED" as const) : ("UNCONFIRMED" as const),
		stopReason: found ? null : ("DELIVERY_UNCONFIRMED" as const),
		deliveredAt: found ? postedAt : null,
		copies: uncertainWriteFeedbackDetail.copies.map((copy) => ({
			...copy,
			...(found
				? { state: "POSTED" as const, postedAt, externalRef: "2481933", readback: null }
				: { state: "WRITE_STARTED" as const, readback: "UNKNOWN" as const }),
		})),
		sends: uncertainWriteFeedbackDetail.sends.map((send) => ({
			...send,
			state: phase === "checking" ? ("PENDING" as const) : ("DONE" as const),
			attemptCount: 8,
		})),
	};
}

/**
 * A comment whose write the provider never confirmed is settled by reading the work again: Check
 * delivery asks for that once, and the sheet follows the check until it lands.
 */
describe("checking delivery of an unconfirmed comment", () => {
	const UNKNOWN_ID = uncertainWriteFeedbackDetail.id;
	const UNKNOWN_LEVEL = `/w/acme/admin/practices/reviews/feedback?detail=feedback:${UNKNOWN_ID}`;
	const RECHECK = "*/workspaces/:workspaceSlug/practices/reviews/feedback/:feedbackId/recheck";
	const UNKNOWN_NOW = /the provider has not confirmed whether it appeared/u;

	it("asks once, follows the check without a reload, and shows what it found", async () => {
		// The sheet's next poll comes on a timer: the test moves the clock to it instead of waiting it out.
		vi.useFakeTimers({ shouldAdvanceTime: true });
		onTestFinished(() => {
			vi.useRealTimers();
		});
		let wire = unknownWire("unknown");
		let rechecks = 0;
		server.use(
			...feedbackCountHandlers(),
			http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/:feedbackId", () =>
				HttpResponse.json(wire),
			),
			http.post(RECHECK, () => {
				rechecks += 1;
				wire = unknownWire("checking");
				return HttpResponse.json(wire, { status: 202 });
			}),
			...reviewHandlers(),
		);
		renderRouteAtWithRouter(UNKNOWN_LEVEL);

		await screen.findByText(UNKNOWN_NOW, undefined, ROUTE_RENDER_WAIT);
		await userEvent.click(screen.getByRole("button", { name: "State and history" }));
		await userEvent.click(screen.getByRole("button", { name: "Check delivery" }));
		await screen.findByText("Checking whether the comment appeared");
		await screen.findByText("This posts nothing.");
		await screen.findByText(
			/Hephaestus is confirming whether a comment it began writing appeared/u,
		);
		expect(screen.queryByRole("button", { name: "Check delivery" })).toBeNull();

		// Landed only once the sheet shows the check queued: nothing else re-reads it from here, so
		// only the sheet's own poll can bring the receipt in.
		wire = unknownWire("found");
		await vi.advanceTimersByTimeAsync(DELIVERY_POLL_MS);
		await screen.findByText("Summary posted", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText(UNKNOWN_NOW)).toBeNull();
		expect(rechecks).toBe(1);
	});

	/** A check refused because the write settled meanwhile says so, and claims no failure. */
	it("reports a refused check and keeps the unknown state honest", async () => {
		let detailReads = 0;
		server.use(
			...feedbackCountHandlers(),
			http.get("*/workspaces/:workspaceSlug/practices/reviews/feedback/:feedbackId", () => {
				detailReads += 1;
				return HttpResponse.json(unknownWire("unknown"));
			}),
			http.post(RECHECK, () =>
				HttpResponse.json(
					{
						status: 409,
						detail: "No copy of this feedback has unknown visibility to recheck.",
					},
					{ status: 409 },
				),
			),
			...reviewHandlers(),
		);
		renderRouteAtWithRouter(UNKNOWN_LEVEL);

		await screen.findByText(UNKNOWN_NOW, undefined, ROUTE_RENDER_WAIT);
		const readsBefore = detailReads;
		await userEvent.click(screen.getByRole("button", { name: "Check delivery" }));
		await screen.findByText("We could not check delivery");
		await screen.findByText("No copy of this feedback has unknown visibility to recheck.");
		await waitFor(() => expect(detailReads).toBeGreaterThan(readsBefore));
		// Within the level: the list under it has failed feedback of its own.
		const level = within(screen.getByRole("dialog"));
		level.getByText(UNKNOWN_NOW);
		expect(level.queryByText("Failed to deliver")).toBeNull();
		await waitFor(() =>
			expect(screen.getByRole("button", { name: "Check delivery" }).hasAttribute("disabled")).toBe(
				false,
			),
		);
	});
});
