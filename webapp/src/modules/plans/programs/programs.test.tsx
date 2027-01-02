import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";
import { exampleWireReference } from "@/stories/integrations/test-data";

import type {
	Program,
	ProgramDocument,
	SaveProgramDraftRequest,
	SetProgramAudienceRequest,
	SetProgramContactRequest,
	SetProgramStatusRequest,
} from "@/api/types.gen";
import { problemType } from "@/lib/problem-detail";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";
import { DRAFT_PROGRAM, NEW_PROGRAM, PUBLISHED_PROGRAM, TIMELINES } from "./program-examples";

const LIST = "/w/acme/admin/plans/programs";
const PROGRAM = `${LIST}/${DRAFT_PROGRAM.id}`;
const API = "*/workspaces/acme/admin/plans/programs";

beforeAll(async () => loadRouteCode(LIST, PROGRAM), ROUTE_RENDER_WAIT.timeout);

/** One program as the server holds it. A test changes it to play another admin. */
interface Held {
	program: Program;
	/** What the server finds wrong with a draft. */
	check: (draft: ProgramDocument) => Program["problems"];
	/** Every body that a write sent, with the name of the write. */
	writes: [string, unknown][];
}

function serve(program: Program, check: Held["check"] = () => []): Held {
	const held: Held = { program, check, writes: [] };
	/** A write against the revision that it names, as the server does it. */
	const write = (name: string, body: { revision: number }, change: () => Partial<Program>) => {
		held.writes.push([name, body]);
		if (body.revision !== held.program.revision) {
			return HttpResponse.json(
				{ type: problemType("changed-since-shown"), title: "Conflict", status: 409 },
				{ status: 409 },
			);
		}
		held.program = { ...held.program, ...change(), revision: held.program.revision + 1 };
		return HttpResponse.json(held.program);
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
							// Alan has not signed in yet, and a program can still name him.
							status: index === 0 ? "ACTIVE" : "UNCLAIMED",
							displayName,
							identities: [
								{
									reference: exampleWireReference({
										provider: "GITHUB",
										kind: "identity",
										id: String(index + 1),
										nativeLabel: displayName.slice(0, 3).toLowerCase(),
									}),
								},
							],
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
		http.post<never, { draft: ProgramDocument }>(API, async ({ request }) => {
			const { draft } = await request.json();
			held.writes.push(["create", draft]);
			held.program = { ...held.program, draft, problems: held.check(draft) };
			return HttpResponse.json(held.program, { status: 201 });
		}),
		http.get(`${API}/:programId`, () => HttpResponse.json(held.program)),
		http.put<never, SaveProgramDraftRequest>(`${API}/:programId/draft`, async ({ request }) => {
			const body = await request.json();
			return write("draft", body, () => ({
				draft: body.draft,
				problems: held.check(body.draft),
				unpublishedChanges: true,
			}));
		}),
		http.patch<never, SetProgramStatusRequest>(`${API}/:programId/status`, async ({ request }) => {
			const body = await request.json();
			return write("status", body, () =>
				body.status === "PUBLISHED"
					? { status: "PUBLISHED", publishedVersion: 1, unpublishedChanges: false }
					: { status: "WITHDRAWN", publishedVersion: undefined },
			);
		}),
		http.put<never, SetProgramAudienceRequest>(
			`${API}/:programId/audience`,
			async ({ request }) => {
				const body = await request.json();
				return write("audience", body, () => ({
					audience: body.audience,
					people: body.accountIds.map((accountId) => ({ accountId, name: "Alan Turing" })),
				}));
			},
		),
		http.put<never, SetProgramContactRequest>(`${API}/:programId/contact`, async ({ request }) => {
			const body = await request.json();
			return write("contact", body, () => ({
				contact: { accountId: body.accountId, name: "Ada Lovelace" },
			}));
		}),
		http.delete(`${API}/:programId/contact`, ({ request }) =>
			write(
				"no contact",
				{ revision: Number(new URL(request.url).searchParams.get("revision")) },
				() => ({ contact: undefined }),
			),
		),
		http.delete(`${API}/:programId`, ({ request }) => {
			held.writes.push(["delete", new URL(request.url).searchParams.get("revision")]);
			return new HttpResponse(null, { status: 204 });
		}),
		http.get(`${API}/:programId/preview`, () =>
			HttpResponse.json({
				revision: held.program.revision,
				problems: held.program.problems,
				timelines: held.program.problems.length > 0 ? [] : TIMELINES,
			}),
		),
		http.get(`${API}/:programId/versions`, () =>
			HttpResponse.json(
				held.program.publishedVersion === undefined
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

const needsPurpose: Held["check"] = ({ purpose }) =>
	purpose === undefined ? [{ field: "purpose", message: "Say what people work toward." }] : [];

/** The first part of the date or time input with this name. */
const firstPartOf = (name: string) => () => {
	const [first] = within(screen.getByRole("group", { name })).getAllByRole("spinbutton");
	if (first === undefined) {
		throw new Error(`The input "${name}" has no parts`);
	}
	return first;
};

describe("an admin prepares a program", () => {
	it("goes from no program to a published one with the keyboard alone", async () => {
		const held = serve(NEW_PROGRAM, needsPurpose);
		const user = userEvent.setup();
		renderRouteAt(LIST);
		await byRole("textbox", { name: "Program name" });

		await tabTo(user, () => screen.getByRole("textbox", { name: "Program name" }));
		await user.keyboard("Spring project{Enter}");

		// The server checked the new draft, and its problem stands beside the field.
		const purpose = await byRole("textbox", { name: "What people work toward" });
		await waitFor(() =>
			expect(purpose.getAttribute("aria-describedby")?.split(" ").map(textOf)).toContain(
				"Say what people work toward.",
			),
		);
		screen.getByText(/There is no preview yet/u);

		await tabTo(user, () => screen.getByRole("textbox", { name: "What people work toward" }));
		await user.keyboard("Show a prototype");
		await tabTo(user, firstPartOf("First day"));
		await user.keyboard("01042027");
		await tabTo(user, firstPartOf("Last day"));
		await user.keyboard("02262027");

		await tabTo(user, () => screen.getByRole("button", { name: "Add step" }));
		await user.keyboard("{Enter}");
		// The new step takes the focus, so the reader types its name at once.
		await user.keyboard("First demo");
		await tabTo(user, firstPartOf("Due date"));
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
		await screen.findByRole("heading", { name: "Ana" }, ROUTE_RENDER_WAIT);
		screen.getByText(/four invented people/u);

		await tabTo(user, () => screen.getByRole("button", { name: "Publish program" }));
		await user.keyboard("{Enter}");
		await byRole("button", { name: "Withdraw program" });
		// The button left with its focus, and the section keeps the reader's place.
		await waitFor(() =>
			expect(document.activeElement).toBe(
				screen.getByRole("region", { name: "Publish or withdraw" }),
			),
		);

		expect(held.writes.map(([name]) => name)).toStrictEqual(["create", "draft", "status"]);
		expect(held.program).toMatchObject({
			status: "PUBLISHED",
			draft: {
				name: "Spring project",
				purpose: "Show a prototype",
				startsOn: "2027-01-04",
				endsOn: "2027-02-26",
				steps: [{ name: "First demo", dueOn: "2027-01-22" }],
				moments: [{ type: "WEEKLY", day: "MONDAY", time: "09:00", help: "Plan the week" }],
			},
		});
	});

	it("saves an incomplete draft, and shows its problem and no preview", async () => {
		const held = serve(DRAFT_PROGRAM, needsPurpose);
		const user = userEvent.setup();
		renderRouteAt(PROGRAM);
		await user.clear(await byRole("textbox", { name: "What people work toward" }));
		await screen.findByText(/without your unsaved changes/u);
		await user.click(screen.getByRole("button", { name: "Save draft" }));

		await byRole("link", { name: "Say what people work toward." });
		screen.getByText(/There is no preview yet/u);
		// Everything else of the program went back unchanged, with both kinds of moment.
		const { purpose: _purpose, moments, ...rest } = DRAFT_PROGRAM.draft;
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

	it("says that a half-typed day is not in the draft, until the saved one is back", async () => {
		serve(DRAFT_PROGRAM);
		const user = userEvent.setup();
		renderRouteAt(PROGRAM);
		const day = within(await byRole("group", { name: "First day" }));
		await user.click(day.getByRole("spinbutton", { name: "month" }));
		await user.keyboard("{Backspace}");
		await user.click(screen.getByRole("textbox", { name: "Name" }));
		await screen.findByText(/^This date is not complete/u);
		await user.click(screen.getByRole("button", { name: "Discard changes" }));
		await waitFor(() => expect(screen.queryByText(/^This date is not complete/u)).toBeNull());
	});

	it("saves a moment without its time, and links the problem to the first part of the time", async () => {
		const held = serve(DRAFT_PROGRAM, () => [
			{ field: "moments[0].time", message: "Say at what time." },
		]);
		const user = userEvent.setup();
		renderRouteAt(PROGRAM);
		const moment = within(await byRole("group", { name: /^Moment 1/u }));
		await user.click(moment.getByRole("spinbutton", { name: "minute" }));
		await user.keyboard("{Backspace}");
		await user.click(screen.getByRole("button", { name: "Discard changes" }));
		expect(moment.getByRole<HTMLInputElement>("spinbutton", { name: "minute" }).value).toBe("00");

		await user.click(moment.getByRole("spinbutton", { name: "minute" }));
		await user.keyboard("{Backspace}");
		await user.click(screen.getByRole("button", { name: "Save draft" }));
		const problem = await byRole("link", { name: "Moment 1: Say at what time." });
		expect(held.program.draft.moments?.[0]?.time).toBeUndefined();
		const hour = moment.getByRole<HTMLInputElement>("spinbutton", { name: "hour" });
		// jsdom does not follow fragment links. The MissingTime story checks focus in a browser.
		expect(hour.id).not.toBe("");
		expect(problem.getAttribute("href")).toBe(`#${hour.id}`);
		await user.click(hour);
		expect(hour.value).toBe("09");

		held.check = () => [];
		await user.keyboard("1430");
		await user.click(screen.getByRole("button", { name: "Save draft" }));
		await waitFor(() => expect(held.program.draft.moments?.[0]?.time).toBe("14:30"));
		await waitFor(() => expect(screen.queryByText("Say at what time.")).toBeNull());
	});

	it("keeps what was typed when another admin changed the program, and does not save again by itself", async () => {
		const held = serve(DRAFT_PROGRAM);
		const user = userEvent.setup();
		renderRouteAt(PROGRAM);
		await user.type(await byRole("textbox", { name: "Name" }), " 2027");
		held.program = {
			...held.program,
			revision: 8,
			draft: { ...held.program.draft, purpose: "The purpose of another admin" },
		};
		await user.click(screen.getByRole("button", { name: "Save draft" }));

		await screen.findByText("Somebody changed this program while you edited it");
		expect(valueOf("Name")).toBe("Final project 2027");
		expect(valueOf("What people work toward")).toBe("The purpose of another admin");
		expect(held.writes).toHaveLength(1);

		await user.click(screen.getByRole("button", { name: "Save draft" }));
		await waitFor(() => expect(held.writes).toHaveLength(2));
		expect(held.writes[1]).toMatchObject([
			"draft",
			{
				revision: 8,
				draft: { name: "Final project 2027", purpose: "The purpose of another admin" },
			},
		]);
		await waitFor(() =>
			expect(screen.queryByText("Somebody changed this program while you edited it")).toBeNull(),
		);
	});

	it("forgets a refused save once the admin discards the changes", async () => {
		const held = serve(DRAFT_PROGRAM);
		const user = userEvent.setup();
		renderRouteAt(PROGRAM);
		await user.type(await byRole("textbox", { name: "Name" }), " 2027");
		held.program = { ...held.program, revision: 8 };
		await user.click(screen.getByRole("button", { name: "Save draft" }));
		await screen.findByText("Somebody changed this program while you edited it");

		await user.click(screen.getByRole("button", { name: "Discard changes" }));
		await user.type(screen.getByRole("textbox", { name: "Name" }), " 2028");
		screen.getByText(/You have unsaved changes/u);
		expect(screen.queryByText("Somebody changed this program while you edited it")).toBeNull();
	});

	it("shows the new state when a program changed before it was withdrawn", async () => {
		const held = serve(PUBLISHED_PROGRAM);
		const user = userEvent.setup();
		renderRouteAt(PROGRAM);
		const withdraw = await byRole("button", { name: "Withdraw program" });
		held.program = {
			...held.program,
			revision: 12,
			draft: { ...held.program.draft, name: "New name" },
		};
		await user.click(withdraw);

		await screen.findByText("We could not withdraw the program");
		await byRole("heading", { name: "New name" });
		expect(held.program.status).toBe("PUBLISHED");

		await user.click(screen.getByRole("button", { name: "Withdraw program" }));
		await byRole("button", { name: "Publish again" });
		await waitFor(() =>
			expect(document.activeElement).toBe(screen.getByRole("region", { name: "Publish" })),
		);
	});

	it("names the people of a program at once, and leaves unsaved changes of the draft alone", async () => {
		const held = serve(DRAFT_PROGRAM);
		const user = userEvent.setup();
		renderRouteAt(PROGRAM);
		await user.type(await byRole("textbox", { name: "Name" }), " 2027");
		await user.click(screen.getByRole("button", { name: "Change people" }));
		const dialog = within(await byRole("dialog", { name: "Change who the program is for" }));
		await user.click(dialog.getByRole("radio", { name: "Named people" }));
		await user.click(await dialog.findByRole("combobox", { name: "Members" }));
		await user.click(await byRole("option", { name: /Alan Turing/u }));
		await user.keyboard("{Escape}");
		await user.click(dialog.getByRole("button", { name: "Save people" }));

		await screen.findByText("1 named person:");
		expect(held.writes).toStrictEqual([
			["audience", { revision: 4, audience: "NAMED_PEOPLE", accountIds: ["2"] }],
		]);
		expect(valueOf("Name")).toBe("Final project 2027");
	});

	it("does not undo a change of the people that arrived while the dialog was open", async () => {
		const held = serve(PUBLISHED_PROGRAM);
		const user = userEvent.setup();
		const queryClient = renderRouteAt(PROGRAM);
		await user.click(await byRole("button", { name: "Change people" }));
		const dialog = within(await byRole("dialog", { name: "Change who the program is for" }));
		const { revision } = held.program;
		held.program = {
			...held.program,
			revision: revision + 1,
			audience: "NAMED_PEOPLE",
			people: [{ accountId: "1", name: "Ada Lovelace" }],
		};
		await act(async () => queryClient.invalidateQueries());
		await screen.findByText("1 named person:");
		await user.click(dialog.getByRole("button", { name: "Save people" }));

		await dialog.findByText("Somebody changed this program while you chose");
		expect(held.program.people).toHaveLength(1);
		await user.click(dialog.getByRole("button", { name: "Save people" }));
		await waitFor(() =>
			expect(held.writes).toMatchObject([
				["audience", { revision }],
				["audience", { revision: revision + 1 }],
			]),
		);
	});

	it("chooses the person to ask, and removes them", async () => {
		const held = serve(PUBLISHED_PROGRAM);
		const user = userEvent.setup();
		const { revision } = held.program;
		renderRouteAt(PROGRAM);
		const contact = within(await byRole("region", { name: "Person to ask" }));
		await user.click(contact.getByRole("button", { name: "Choose person" }));
		const dialog = within(await byRole("dialog", { name: "Change the person to ask" }));
		await user.click(await dialog.findByRole("combobox", { name: "Person to ask" }));
		// Alan has not signed in, so he could not see that the program names him.
		await byRole("option", { name: /Ada Lovelace/u });
		expect(screen.queryByRole("option", { name: /Alan Turing/u })).toBeNull();
		await user.click(screen.getByRole("option", { name: /Ada Lovelace/u }));
		await user.click(dialog.getByRole("button", { name: "Save person" }));
		await contact.findByText("Ada Lovelace");

		await user.click(contact.getByRole("button", { name: "Change person" }));
		const again = within(await byRole("dialog", { name: "Change the person to ask" }));
		await user.click(again.getByRole("combobox", { name: "Person to ask" }));
		await user.click(await byRole("option", { name: "Nobody" }));
		await user.click(again.getByRole("button", { name: "Save person" }));
		await contact.findByText("No contact selected.");
		expect(held.writes).toStrictEqual([
			["contact", { revision, accountId: "1" }],
			["no contact", { revision: revision + 1 }],
		]);
	});

	it("asks again when the named person took their name off while the dialog was open", async () => {
		const held = serve({ ...PUBLISHED_PROGRAM, contact: { accountId: "1", name: "Ada Lovelace" } });
		const user = userEvent.setup();
		renderRouteAt(PROGRAM);
		await user.click(await byRole("button", { name: "Change person" }));
		const dialog = within(await byRole("dialog", { name: "Change the person to ask" }));
		await dialog.findByRole("combobox", { name: "Person to ask" });
		held.program = { ...held.program, revision: held.program.revision + 1, contact: undefined };
		await user.click(dialog.getByRole("button", { name: "Save person" }));

		await dialog.findByText(/The program names nobody to ask now\./u);
		expect(held.program.contact).toBeUndefined();
	});

	it("says that the preview failed when the newer program cannot be read", async () => {
		const held = serve(DRAFT_PROGRAM);
		const user = userEvent.setup();
		const queryClient = renderRouteAt(PROGRAM);
		await screen.findByRole("heading", { name: "Ana" }, ROUTE_RENDER_WAIT);
		held.program = { ...held.program, revision: 8 };
		server.use(http.get(`${API}/:programId`, () => new HttpResponse(null, { status: 500 })));
		await act(async () => queryClient.invalidateQueries());

		const retry = await byRole("button", { name: /^Retry/u });
		server.use(http.get(`${API}/:programId`, () => HttpResponse.json(held.program)));
		await user.click(retry);
		await screen.findByRole("heading", { name: "Ana" }, ROUTE_RENDER_WAIT);
	});

	it("deletes a program after a warning, and goes back to the list", async () => {
		const held = serve(DRAFT_PROGRAM);
		const user = userEvent.setup();
		renderRouteAt(PROGRAM);
		await user.type(await byRole("textbox", { name: "Name" }), " 2027");
		await user.click(screen.getByRole("button", { name: "Delete program" }));
		const dialog = within(await byRole("alertdialog"));
		dialog.getByText(/You cannot undo this/u);
		await user.click(dialog.getByRole("button", { name: "Delete program" }));

		await byRole("link", { name: "Manage", current: "page" });
		expect(held.writes).toStrictEqual([["delete", "4"]]);
	});
});

function textOf(id: string): string | null | undefined {
	return document.getElementById(id)?.textContent;
}

function valueOf(name: string): string {
	return screen.getByRole<HTMLInputElement>("textbox", { name }).value;
}
