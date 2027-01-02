import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it } from "vitest";

import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

import {
	API,
	byRole,
	comeBack,
	MANAGE,
	PUBLISHED,
	refused,
	serveManage,
	WITH_DRAFT,
} from "./learning-server-fixture";
import { practiceText } from "./manage-examples";

beforeAll(
	async () => loadRouteCode(`${MANAGE}/resources`, `${MANAGE}/resources/${PUBLISHED}`),
	ROUTE_RENDER_WAIT.timeout,
);

const openEntry = async (key: string) => {
	const user = userEvent.setup();
	const { router } = renderRouteAtWithRouter(`${MANAGE}/resources/${key}`);
	return { user, router, summary: await byRole("textbox", { name: "Summary" }) };
};

const valueOf = (control: HTMLElement) => {
	if (!(control instanceof HTMLTextAreaElement || control instanceof HTMLInputElement)) {
		throw new TypeError("Not a text field");
	}
	return control.value;
};

describe("an admin writes the text of a practice", () => {
	it("starts a draft from the version in use, then publishes that draft", async () => {
		const { held } = serveManage();
		const { user, summary } = await openEntry(PUBLISHED);
		await user.clear(summary);
		await user.type(summary, "One issue, one thing.");
		await user.click(screen.getByRole("button", { name: "Save draft" }));
		await screen.findByText(/Members see the published text until you publish this one/u);

		await user.click(screen.getByRole("button", { name: "Publish" }));
		await screen.findByText("Members see this text.");

		expect(held.writes).toMatchObject([
			[
				"save",
				{
					content: { summary: "One issue, one thing." },
					expectedRevision: null,
					currentVersion: 3,
					placeHidden: false,
				},
			],
			["publish", { expectedRevision: 1 }],
		]);
		expect(valueOf(screen.getByRole("textbox", { name: "Summary" }))).toBe("One issue, one thing.");
	});

	it("keeps what the admin writes when another admin starts a draft, and saves it over theirs on request", async () => {
		const { held, keep } = serveManage();
		const { user, summary } = await openEntry(PUBLISHED);
		await user.clear(summary);
		await user.type(summary, "Mine.");

		keep(PUBLISHED, { ...practiceText, summary: "Theirs." }, 5);
		comeBack();
		await waitFor(() => expect(held.draftReads).toBe(1));
		expect(valueOf(screen.getByRole("textbox", { name: "Summary" }))).toBe("Mine.");

		await user.click(screen.getByRole("button", { name: "Save draft" }));
		await screen.findByText(/Grace Hopper saved this draft/u);
		expect(valueOf(screen.getByRole("textbox", { name: "Summary" }))).toBe("Mine.");

		// The save reads what the server has first. Until the answer, nobody can change or replace the text.
		const theirs = deferred();
		held.draftGate = theirs.promise;
		await user.click(screen.getByRole("button", { name: "Save mine" }));
		expect(screen.getByRole("textbox", { name: "Summary" }).matches(":disabled")).toBe(true);
		expect(screen.getByRole("button", { name: "Load theirs" }).matches(":disabled")).toBe(true);
		theirs.resolve();
		await screen.findByText(/Members see the published text until you publish this one/u);
		expect(held.writes.map(([, body]) => body)).toStrictEqual([
			expect.objectContaining({ expectedRevision: null, currentVersion: 3 }),
			expect.objectContaining({ expectedRevision: 5, currentVersion: null }),
		]);
		expect(held.drafts.get(PUBLISHED)?.summary).toBe("Mine.");
	});

	it("does not save over a draft that the list names and the page does not show yet", async () => {
		const { held, keep } = serveManage();
		const { user, summary } = await openEntry(PUBLISHED);
		const theirs = deferred();
		held.draftGate = theirs.promise;
		keep(PUBLISHED, { ...practiceText, summary: "Theirs." }, 5);
		comeBack();
		await waitFor(() => expect(held.listReads).toBe(2));
		await waitFor(() => expect(held.draftReads).toBe(1));

		await user.type(summary, " And mine.");
		await user.click(screen.getByRole("button", { name: "Save draft" }));
		await screen.findByText(/Grace Hopper saved this draft/u);
		theirs.resolve();

		expect(held.writes).toMatchObject([["save", { expectedRevision: null, currentVersion: 3 }]]);
		expect(held.drafts.get(PUBLISHED)?.summary).toBe("Theirs.");
	});

	it("loads the text of the other admin on request", async () => {
		const { keep } = serveManage();
		const { user, summary } = await openEntry(WITH_DRAFT);
		await user.type(summary, " And mine.");
		keep(WITH_DRAFT, { ...practiceText, summary: "Theirs." }, 4);

		await user.click(screen.getByRole("button", { name: "Save draft" }));
		await user.click(await byRole("button", { name: "Load theirs" }));
		await waitFor(() =>
			expect(valueOf(screen.getByRole("textbox", { name: "Summary" }))).toBe("Theirs."),
		);
		expect(screen.queryByRole("button", { name: "Load theirs" })).toBeNull();
	});

	it("keeps the saved draft when the server refuses to publish it, and says why", async () => {
		const { held } = serveManage();
		const { user } = await openEntry(WITH_DRAFT);
		await user.type(screen.getByRole("textbox", { name: "Page" }), "<script>");
		await user.click(screen.getByRole("button", { name: "Publish" }));

		await screen.findByText("This text is not published");
		screen.getByText("The page holds HTML. Remove it.");
		expect(held.writes.map(([name]) => name)).toStrictEqual(["save", "publish"]);
		// The second try sends the draft that the server has, and not the text again.
		await user.click(screen.getByRole("button", { name: "Publish" }));
		await waitFor(() => expect(held.writes).toHaveLength(3));
		expect(held.writes.at(-1)).toStrictEqual(["publish", { expectedRevision: 4 }]);
	});

	it("shows the published text after the draft is discarded", async () => {
		const { held } = serveManage();
		const { user } = await openEntry(WITH_DRAFT);
		await user.click(screen.getByRole("button", { name: "Discard draft" }));
		const question = await byRole("alertdialog");
		await user.click(within(question).getByRole("button", { name: "Discard draft" }));

		await screen.findByText("Members see this text.");
		expect(held.writes).toStrictEqual([["discard", "?expectedRevision=3"]]);
		expect(valueOf(screen.getByRole("textbox", { name: "Page" }))).toBe("Text.");
	});

	it("does not show a discarded draft again when another admin starts the next one", async () => {
		const { held, keep } = serveManage();
		const { user } = await openEntry(WITH_DRAFT);
		await user.click(screen.getByRole("button", { name: "Discard draft" }));
		await user.click(
			within(await byRole("alertdialog")).getByRole("button", { name: "Discard draft" }),
		);
		await screen.findByText("Members see this text.");
		await waitFor(() => expect(held.listReads).toBe(2));

		const theirs = deferred();
		held.draftGate = theirs.promise;
		keep(WITH_DRAFT, { ...practiceText, page: "Theirs." }, 9);
		const readsBefore = held.draftReads;
		comeBack();
		await waitFor(() => expect(held.draftReads).toBe(readsBefore + 1));
		expect(valueOf(screen.getByRole("textbox", { name: "Page" }))).toBe("Text.");

		theirs.resolve();
		await waitFor(() =>
			expect(valueOf(screen.getByRole("textbox", { name: "Page" }))).toBe("Theirs."),
		);
	});

	it("puts an earlier version in use with the version that the admin saw", async () => {
		const { held } = serveManage();
		const { user } = await openEntry(PUBLISHED);
		await user.click(await byRole("button", { name: /^Use this version ?2$/u }));
		await waitFor(() =>
			expect(valueOf(screen.getByRole("textbox", { name: "Summary" }))).toBe(
				"The earlier summary.",
			),
		);
		expect(held.writes).toStrictEqual([["use 2", { currentVersion: 3 }]]);
	});

	it("says that an entry is gone", async () => {
		serveManage();
		renderRouteAtWithRouter(`${MANAGE}/resources/no-such-practice`);
		await screen.findByText(/could not find/iu, undefined, ROUTE_RENDER_WAIT);
	});

	it("has no page for an outcome at the address of a resource", async () => {
		serveManage();
		renderRouteAtWithRouter(`${MANAGE}/resources/limiting-work-to-one-thing`);
		await screen.findByText(/could not find/iu, undefined, ROUTE_RENDER_WAIT);
	});
});

const DRAFT = "pair-on-risky-changes";
const askToDelete = async (user: ReturnType<typeof userEvent.setup>) => {
	await user.click(await byRole("button", { name: "More actions for Pair on risky changes" }));
	await user.click(await byRole("menuitem", { name: "Delete" }));
	return byRole("alertdialog");
};

describe("an admin deletes a draft that nobody published", () => {
	it("sends the draft that the admin saw, and leaves the page", async () => {
		const { held } = serveManage();
		const { user, router, summary } = await openEntry(DRAFT);
		// Nobody asks about these words after the yes to the delete.
		await user.type(summary, " More.");
		const question = await askToDelete(user);
		await user.click(within(question).getByRole("button", { name: /^Delete/u }));

		await waitFor(() => expect(router.state.location.pathname).toBe(`${MANAGE}/resources`));
		expect(held.writes).toStrictEqual([["delete", "?expectedRevision=1"]]);
		await waitFor(() => expect(document.activeElement).toBe(screen.getByRole("main")));
	});

	it("waits for the answer, and leaves an admin who went elsewhere alone", async () => {
		const { held } = serveManage();
		const answer = deferred();
		server.use(
			http.delete(`${API}/entries/:key`, async () => {
				await answer.promise;
				held.entries = held.entries.filter(({ key }) => key !== DRAFT);
				return new HttpResponse(null, { status: 204 });
			}),
		);
		const { user, router, summary } = await openEntry(DRAFT);
		const question = await askToDelete(user);
		await user.click(within(question).getByRole("button", { name: /^Delete/u }));
		await waitFor(() => expect(summary.matches(":disabled")).toBe(true));

		const elsewhere = `${MANAGE}/resources/${PUBLISHED}`;
		await act(async () => router.navigate({ href: elsewhere }));
		answer.resolve();
		await screen.findByText("Practice deleted");
		expect(router.state.location.pathname).toBe(elsewhere);
	});

	it("says why the server kept it, and stays on the page", async () => {
		serveManage();
		server.use(http.delete(`${API}/entries/:key`, () => refused("learning-entry-in-use")));
		const { user, router } = await openEntry(DRAFT);
		const question = await askToDelete(user);
		await user.click(within(question).getByRole("button", { name: /^Delete/u }));

		await screen.findByText(/Another admin published it in the meantime/u);
		expect(router.state.location.pathname).toBe(`${MANAGE}/resources/${DRAFT}`);
	});
});
