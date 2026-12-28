import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import type {
	MentoringPlan,
	MentoringPlanDocument,
	SaveMentoringPlanDraftRequest,
	SetMentoringPlanAudienceRequest,
	SetMentoringPlanContactRequest,
	SetMentoringPlanStatusRequest,
} from "@/api/types.gen";
import {
	DRAFT_PLAN,
	NEW_PLAN,
	PUBLISHED_PLAN,
	TIMELINES,
} from "@/areas/mentor/admin/plans/fixtures";
import { problemType } from "@/lib/problem-detail";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const LIST = "/w/acme/admin/mentoring-plans";
const PLAN = `${LIST}/${DRAFT_PLAN.id}`;
const API = "*/workspaces/acme/admin/mentoring-plans";

beforeAll(async () => loadRouteCode(LIST, PLAN), ROUTE_RENDER_WAIT.timeout);

/** One plan as the server holds it. A test changes it to play another admin. */
interface Held {
	plan: MentoringPlan;
	/** What the server finds wrong with a draft. */
	check: (draft: MentoringPlanDocument) => MentoringPlan["problems"];
	/** Every body that a write sent, with the name of the write. */
	writes: [string, unknown][];
}

function serve(plan: MentoringPlan, check: Held["check"] = () => []): Held {
	const held: Held = { plan, check, writes: [] };
	/** A write against the revision that it names, as the server does it. */
	const write = (
		name: string,
		body: { revision: number },
		change: () => Partial<MentoringPlan>,
	) => {
		held.writes.push([name, body]);
		if (body.revision !== held.plan.revision) {
			return HttpResponse.json(
				{ type: problemType("changed-since-shown"), title: "Conflict", status: 409 },
				{ status: 409 },
			);
		}
		held.plan = { ...held.plan, ...change(), revision: held.plan.revision + 1 };
		return HttpResponse.json(held.plan);
	};
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme", () => HttpResponse.json(workspaceListItem("acme"))),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/members", () =>
			HttpResponse.json({
				content: ["Ada Lovelace", "Alan Turing"].map((displayName, index) =>
					ownMembership("MEMBER", {
						account: {
							id: String(index + 1),
							// Alan has not signed in yet, and a plan can still name him.
							status: index === 0 ? "ACTIVE" : "UNCLAIMED",
							displayName,
							identities: [{ provider: "GITHUB", login: displayName.slice(0, 3).toLowerCase() }],
						},
					}),
				),
				page: 0,
				size: 100,
				totalElements: 2,
				totalPages: 1,
			}),
		),
		http.get(API, () => HttpResponse.json([])),
		http.post<never, { draft: MentoringPlanDocument }>(API, async ({ request }) => {
			const { draft } = await request.json();
			held.writes.push(["create", draft]);
			held.plan = { ...held.plan, draft, problems: held.check(draft) };
			return HttpResponse.json(held.plan, { status: 201 });
		}),
		http.get(`${API}/:planId`, () => HttpResponse.json(held.plan)),
		http.put<never, SaveMentoringPlanDraftRequest>(`${API}/:planId/draft`, async ({ request }) => {
			const body = await request.json();
			return write("draft", body, () => ({
				draft: body.draft,
				problems: held.check(body.draft),
				unpublishedChanges: true,
			}));
		}),
		http.patch<never, SetMentoringPlanStatusRequest>(
			`${API}/:planId/status`,
			async ({ request }) => {
				const body = await request.json();
				return write("status", body, () =>
					body.status === "PUBLISHED"
						? { status: "PUBLISHED", publishedVersion: 1, unpublishedChanges: false }
						: { status: "WITHDRAWN", publishedVersion: undefined },
				);
			},
		),
		http.put<never, SetMentoringPlanAudienceRequest>(
			`${API}/:planId/audience`,
			async ({ request }) => {
				const body = await request.json();
				return write("audience", body, () => ({
					audience: body.audience,
					people: body.accountIds.map((accountId) => ({ accountId, name: "Alan Turing" })),
				}));
			},
		),
		http.put<never, SetMentoringPlanContactRequest>(
			`${API}/:planId/contact`,
			async ({ request }) => {
				const body = await request.json();
				return write("contact", body, () => ({
					contact: { accountId: body.accountId, name: "Ada Lovelace" },
				}));
			},
		),
		http.delete(`${API}/:planId/contact`, ({ request }) =>
			write(
				"no contact",
				{ revision: Number(new URL(request.url).searchParams.get("revision")) },
				() => ({ contact: undefined }),
			),
		),
		http.delete(`${API}/:planId`, ({ request }) => {
			held.writes.push(["delete", new URL(request.url).searchParams.get("revision")]);
			return new HttpResponse(null, { status: 204 });
		}),
		http.get(`${API}/:planId/preview`, () =>
			HttpResponse.json({
				revision: held.plan.revision,
				problems: held.plan.problems,
				timelines: held.plan.problems.length > 0 ? [] : TIMELINES,
			}),
		),
		http.get(`${API}/:planId/versions`, () =>
			HttpResponse.json(
				held.plan.publishedVersion === undefined
					? []
					: [{ number: 1, publishedAt: "2027-01-02T10:00:00Z" }],
			),
		),
	);
	return held;
}

const byRole = async (...query: Parameters<typeof screen.findByRole>) =>
	screen.findByRole(query[0], query[1], ROUTE_RENDER_WAIT);

/** Moves with Tab alone until the control has the focus, as somebody without a mouse does. */
async function tabTo(user: ReturnType<typeof userEvent.setup>, control: () => HTMLElement) {
	const seen = new Set<Element | null>();
	while (document.activeElement !== control()) {
		await user.tab();
		const { activeElement } = document;
		if (activeElement !== document.body && seen.has(activeElement)) {
			throw new Error(`Tab never reached ${control().outerHTML.slice(0, 200)}`);
		}
		seen.add(activeElement);
	}
}

const needsGoal: Held["check"] = ({ goal }) =>
	goal === undefined ? [{ field: "goal", message: "Say what people work toward." }] : [];

/** The first part of the date or time input with this name. */
const firstPartOf = (name: string) => () => {
	const [first] = within(screen.getByRole("group", { name })).getAllByRole("spinbutton");
	if (first === undefined) {
		throw new Error(`The input "${name}" has no parts`);
	}
	return first;
};

describe("an admin prepares a Mentoring Plan", () => {
	it("goes from no plan to a published one with the keyboard alone", async () => {
		const held = serve(NEW_PLAN, needsGoal);
		const user = userEvent.setup();
		renderRouteAt(LIST);
		await byRole("textbox", { name: "Plan name" });

		await tabTo(user, () => screen.getByRole("textbox", { name: "Plan name" }));
		await user.keyboard("Spring project{Enter}");

		// The server checked the new draft, and its problem stands beside the field.
		const goal = await byRole("textbox", { name: "Goal" });
		await waitFor(() =>
			expect(goal.getAttribute("aria-describedby")?.split(" ").map(textOf)).toContain(
				"Say what people work toward.",
			),
		);
		screen.getByText(/Fix the problems in the draft and save it/u);

		await tabTo(user, () => screen.getByRole("textbox", { name: "Goal" }));
		await user.keyboard("Show a prototype");
		await tabTo(user, firstPartOf("First day"));
		await user.keyboard("01042027");
		await tabTo(user, firstPartOf("Last day"));
		await user.keyboard("02262027");

		await tabTo(user, () => screen.getByRole("button", { name: "Add milestone" }));
		await user.keyboard("{Enter}");
		// The new milestone takes the focus, so the reader types its name at once.
		await user.keyboard("First demo");
		await tabTo(user, firstPartOf("Date"));
		await user.keyboard("01222027");

		await tabTo(user, () => screen.getByRole("button", { name: "Add weekly moment" }));
		await user.keyboard("{Enter}");
		await user.keyboard("{Enter}");
		await byRole("option", { name: "Monday" });
		await user.keyboard("Mon{Enter}");
		await tabTo(user, firstPartOf("Time"));
		await user.keyboard("09:00");
		await tabTo(user, () =>
			screen.getByRole("textbox", { name: "What Hephaestus should help with" }),
		);
		await user.keyboard("Plan the week");

		await tabTo(user, () => screen.getByRole("button", { name: "Save draft" }));
		await user.keyboard("{Enter}");
		await screen.findByRole("combobox", { name: "Example person" }, ROUTE_RENDER_WAIT);
		screen.getByText(/Plans do not send messages yet/u);

		await tabTo(user, () => screen.getByRole("button", { name: "Publish plan" }));
		await user.keyboard("{Enter}");
		await screen.findByText(/Version 1 is published/u);
		// The button left with its focus, and the section keeps the reader's place.
		await waitFor(() =>
			expect(document.activeElement).toBe(screen.getByRole("region", { name: "Status" })),
		);

		expect(held.writes.map(([name]) => name)).toStrictEqual(["create", "draft", "status"]);
		expect(held.plan).toMatchObject({
			status: "PUBLISHED",
			draft: {
				name: "Spring project",
				goal: "Show a prototype",
				startsOn: "2027-01-04",
				endsOn: "2027-02-26",
				milestones: [{ name: "First demo", date: "2027-01-22" }],
				moments: [{ type: "WEEKLY", day: "MONDAY", time: "09:00", help: "Plan the week" }],
			},
		});
	});

	it("saves an incomplete draft, and shows its problem and no preview", async () => {
		const held = serve(DRAFT_PLAN, needsGoal);
		const user = userEvent.setup();
		renderRouteAt(PLAN);
		await user.clear(await byRole("textbox", { name: "Goal" }));
		await screen.findByText(/The preview uses the last saved draft/u);
		await user.click(screen.getByRole("button", { name: "Save draft" }));

		await byRole("link", { name: "Say what people work toward." });
		screen.getByText(/Fix the problems in the draft and save it/u);
		// Everything else of the plan went back unchanged, with both kinds of moment.
		const { goal: _goal, moments, ...rest } = DRAFT_PLAN.draft;
		expect(held.writes).toStrictEqual([
			[
				"draft",
				{
					revision: 4,
					draft: {
						...rest,
						moments: moments?.map((moment) => ({ ...moment, time: moment.time?.slice(0, 5) })),
					},
				},
			],
		]);
	});

	it("saves a moment without its time, and links the problem to the first part of the time", async () => {
		const held = serve(DRAFT_PLAN, () => [
			{ field: "moments[0].time", message: "Say at what time." },
		]);
		const user = userEvent.setup();
		renderRouteAt(PLAN);
		const moment = within(await byRole("group", { name: /^Moment 1/u }));
		await user.click(moment.getByRole("spinbutton", { name: "minute" }));
		await user.keyboard("{Backspace}");
		await user.click(screen.getByRole("button", { name: "Discard changes" }));
		expect(moment.getByRole<HTMLInputElement>("spinbutton", { name: "minute" }).value).toBe("00");

		await user.click(moment.getByRole("spinbutton", { name: "minute" }));
		await user.keyboard("{Backspace}");
		await user.click(screen.getByRole("button", { name: "Save draft" }));
		const problem = await byRole("link", { name: "Say at what time." });
		expect(held.plan.draft.moments?.[0]?.time).toBeUndefined();
		const hour = moment.getByRole<HTMLInputElement>("spinbutton", { name: "hour" });
		// jsdom does not follow fragment links. The MissingTime story checks focus in a browser.
		expect(hour.id).not.toBe("");
		expect(problem.getAttribute("href")).toBe(`#${hour.id}`);
		await user.click(hour);
		expect(hour.value).toBe("09");

		held.check = () => [];
		await user.keyboard("1430");
		await user.click(screen.getByRole("button", { name: "Save draft" }));
		await waitFor(() => expect(held.plan.draft.moments?.[0]?.time).toBe("14:30"));
		await waitFor(() => expect(screen.queryByText("Say at what time.")).toBeNull());
	});

	it("keeps what was typed when another admin changed the plan, and does not save again by itself", async () => {
		const held = serve(DRAFT_PLAN);
		const user = userEvent.setup();
		renderRouteAt(PLAN);
		await user.type(await byRole("textbox", { name: "Name" }), " 2027");
		held.plan = {
			...held.plan,
			revision: 8,
			draft: { ...held.plan.draft, goal: "The goal of another admin" },
		};
		await user.click(screen.getByRole("button", { name: "Save draft" }));

		await screen.findByText("Someone else changed this plan");
		expect(valueOf("Name")).toBe("Final project plan 2027");
		expect(valueOf("Goal")).toBe("The goal of another admin");
		expect(held.writes).toHaveLength(1);

		await user.click(screen.getByRole("button", { name: "Save draft" }));
		await waitFor(() => expect(held.writes).toHaveLength(2));
		expect(held.writes[1]).toMatchObject([
			"draft",
			{
				revision: 8,
				draft: { name: "Final project plan 2027", goal: "The goal of another admin" },
			},
		]);
		await waitFor(() => expect(screen.queryByText("Someone else changed this plan")).toBeNull());
	});

	it("forgets a refused save once the admin discards the changes", async () => {
		const held = serve(DRAFT_PLAN);
		const user = userEvent.setup();
		renderRouteAt(PLAN);
		await user.type(await byRole("textbox", { name: "Name" }), " 2027");
		held.plan = { ...held.plan, revision: 8 };
		await user.click(screen.getByRole("button", { name: "Save draft" }));
		await screen.findByText("Someone else changed this plan");

		await user.click(screen.getByRole("button", { name: "Discard changes" }));
		await user.type(screen.getByRole("textbox", { name: "Name" }), " 2028");
		screen.getByText(/You have unsaved changes/u);
		expect(screen.queryByText("Someone else changed this plan")).toBeNull();
	});

	it("shows the new state when a plan changed before it was withdrawn", async () => {
		const held = serve(PUBLISHED_PLAN);
		const user = userEvent.setup();
		renderRouteAt(PLAN);
		await user.click(await byRole("button", { name: "More plan actions" }));
		const withdraw = await byRole("menuitem", { name: "Withdraw plan" });
		held.plan = { ...held.plan, revision: 12, draft: { ...held.plan.draft, name: "New name" } };
		await user.click(withdraw);

		await screen.findByText("Couldn’t withdraw the plan");
		await byRole("heading", { name: "New name" });
		expect(held.plan.status).toBe("PUBLISHED");

		await user.click(await byRole("button", { name: "More plan actions" }));
		await user.click(await byRole("menuitem", { name: "Withdraw plan" }));
		await byRole("button", { name: "Publish again" });
		await waitFor(() =>
			expect(document.activeElement).toBe(
				screen.getByRole("button", { name: "More plan actions" }),
			),
		);
	});

	it("names the people of a plan at once, and leaves unsaved changes of the draft alone", async () => {
		const held = serve(DRAFT_PLAN);
		const user = userEvent.setup();
		renderRouteAt(PLAN);
		await user.type(await byRole("textbox", { name: "Name" }), " 2027");
		await user.click(screen.getByRole("button", { name: "Edit audience" }));
		const dialog = within(await byRole("dialog", { name: "Edit plan audience" }));
		await user.click(dialog.getByRole("radio", { name: "Selected members" }));
		await user.click(await dialog.findByRole("combobox", { name: "Members" }));
		await user.click(await byRole("option", { name: /Alan Turing/u }));
		await user.keyboard("{Escape}");
		await user.click(dialog.getByRole("button", { name: "Save audience" }));

		await within(await byRole("list", { name: "Selected members" })).findByText("Alan Turing");
		expect(held.writes).toStrictEqual([
			["audience", { revision: 4, audience: "NAMED_PEOPLE", accountIds: ["2"] }],
		]);
		expect(valueOf("Name")).toBe("Final project plan 2027");
	});

	it("does not undo a change of the people that arrived while the dialog was open", async () => {
		const held = serve(PUBLISHED_PLAN);
		const user = userEvent.setup();
		const queryClient = renderRouteAt(PLAN);
		await user.click(await byRole("button", { name: "Edit audience" }));
		const dialog = within(await byRole("dialog", { name: "Edit plan audience" }));
		const { revision } = held.plan;
		held.plan = {
			...held.plan,
			revision: revision + 1,
			audience: "NAMED_PEOPLE",
			people: [{ accountId: "1", name: "Ada Lovelace" }],
		};
		await act(async () => queryClient.invalidateQueries());
		const audience = within(await byRole("region", { name: "Plan audience" }));
		await within(await audience.findByRole("list", { name: "Selected members" })).findByText(
			"Ada Lovelace",
		);
		await user.click(dialog.getByRole("button", { name: "Save audience" }));

		await dialog.findByText("Someone else changed this plan");
		expect(held.plan.people).toHaveLength(1);
		await user.click(dialog.getByRole("button", { name: "Save audience" }));
		await waitFor(() =>
			expect(held.writes).toMatchObject([
				["audience", { revision }],
				["audience", { revision: revision + 1 }],
			]),
		);
	});

	it("chooses the person to ask, and removes them", async () => {
		const held = serve(PUBLISHED_PLAN);
		const user = userEvent.setup();
		const { revision } = held.plan;
		renderRouteAt(PLAN);
		const contact = within(await byRole("region", { name: "Plan contact" }));
		await user.click(contact.getByRole("button", { name: "Choose contact" }));
		const dialog = within(await byRole("dialog", { name: "Change plan contact" }));
		await user.click(await dialog.findByRole("combobox", { name: "Plan contact" }));
		// Alan has not signed in, so he could not see that the plan names him.
		await byRole("option", { name: /Ada Lovelace/u });
		expect(screen.queryByRole("option", { name: /Alan Turing/u })).toBeNull();
		await user.click(screen.getByRole("option", { name: /Ada Lovelace/u }));
		await user.click(dialog.getByRole("button", { name: "Save contact" }));
		await contact.findByText("Ada Lovelace");

		await user.click(contact.getByRole("button", { name: "Change contact" }));
		const again = within(await byRole("dialog", { name: "Change plan contact" }));
		await user.click(again.getByRole("combobox", { name: "Plan contact" }));
		await user.click(await byRole("option", { name: "No contact" }));
		await user.click(again.getByRole("button", { name: "Save contact" }));
		await contact.findByText("No contact selected");
		expect(held.writes).toStrictEqual([
			["contact", { revision, accountId: "1" }],
			["no contact", { revision: revision + 1 }],
		]);
	});

	it("asks again when the named person took their name off while the dialog was open", async () => {
		const held = serve({ ...PUBLISHED_PLAN, contact: { accountId: "1", name: "Ada Lovelace" } });
		const user = userEvent.setup();
		renderRouteAt(PLAN);
		await user.click(await byRole("button", { name: "Change contact" }));
		const dialog = within(await byRole("dialog", { name: "Change plan contact" }));
		await dialog.findByRole("combobox", { name: "Plan contact" });
		held.plan = { ...held.plan, revision: held.plan.revision + 1, contact: undefined };
		await user.click(dialog.getByRole("button", { name: "Save contact" }));

		await dialog.findByText(/Plan contact removed/u);
		expect(held.plan.contact).toBeUndefined();
	});

	it("says that the preview failed when the newer plan cannot be read", async () => {
		const held = serve(DRAFT_PLAN);
		const user = userEvent.setup();
		const queryClient = renderRouteAt(PLAN);
		await screen.findByRole("combobox", { name: "Example person" }, ROUTE_RENDER_WAIT);
		held.plan = { ...held.plan, revision: 8 };
		server.use(http.get(`${API}/:planId`, () => new HttpResponse(null, { status: 500 })));
		await act(async () => queryClient.invalidateQueries());

		const retry = await byRole("button", { name: /^Retry/u });
		server.use(http.get(`${API}/:planId`, () => HttpResponse.json(held.plan)));
		await user.click(retry);
		await screen.findByRole("combobox", { name: "Example person" }, ROUTE_RENDER_WAIT);
	});

	it("deletes a plan after a warning, and goes back to the list", async () => {
		const held = serve(DRAFT_PLAN);
		const user = userEvent.setup();
		renderRouteAt(PLAN);
		await user.type(await byRole("textbox", { name: "Name" }), " 2027");
		await user.click(await byRole("button", { name: "More plan actions" }));
		await user.click(await byRole("menuitem", { name: "Delete plan" }));
		const dialog = within(await byRole("alertdialog"));
		dialog.getByText(/You can’t undo this/u);
		await user.click(dialog.getByRole("button", { name: "Delete plan" }));

		await byRole("heading", { name: "Mentoring" });
		expect(held.writes).toStrictEqual([["delete", "4"]]);
	});
});

function textOf(id: string): string | null | undefined {
	return document.getElementById(id)?.textContent;
}

function valueOf(name: string): string {
	return screen.getByRole<HTMLInputElement>("textbox", { name }).value;
}
