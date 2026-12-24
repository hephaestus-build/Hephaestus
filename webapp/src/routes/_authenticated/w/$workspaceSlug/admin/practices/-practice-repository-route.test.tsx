import type { QueryClient } from "@tanstack/react-query";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import { getPracticeGuidanceOptions } from "@/api/@tanstack/react-query.gen";
import type { ItemRef, PracticeRepository, PracticeRepositorySync } from "@/api/types.gen";
import { definitionOf } from "@/areas/practices/admin/practice-editor/fixtures";
import { detailSearch } from "@/components/layout/detail-drawer/detail-stack";
import type { Wire } from "@/lib/dates";
import { stringifySearch } from "@/lib/router-search";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { dismissConfirmAccess } from "@/test/confirm-access";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";
import { type Answer, failed, ok, serve, signInAgain } from "@/test/serve";

import {
	practiceSetupHandlers,
	practicesHandlers,
	wireGuidance,
	wirePractice,
} from "./-practice-server";

beforeAll(async () => loadRouteCode("/w/acme/admin/practices"), ROUTE_RENDER_WAIT.timeout);

beforeEach(() => {
	server.use(
		...practiceSetupHandlers(),
		// The admin chrome reads the integration catalog for its menu.
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
	);
});

const SETTING_URL = "*/workspaces/:workspaceSlug/practice-repository";
const SYNC_URL = "*/workspaces/:workspaceSlug/practice-repository/sync";
const EDITED_IN_URL =
	"*/workspaces/:workspaceSlug/practice-repository/practices/:practiceSlug/edited-in";

const practiceRepository: Wire<PracticeRepository> = {
	repositoryItemId: "7",
	nameWithOwner: "acme/practices",
	defaultBranch: "main",
	directory: ".hephaestus/practices",
};

const handbook: Wire<PracticeRepository> = {
	...practiceRepository,
	repositoryItemId: "8",
	nameWithOwner: "acme/handbook",
};

/** The empty answer of a write, and of the read where the workspace has no practice repository. */
const empty: Answer = () => new HttpResponse(null, { status: 204 });

const refusal = (detail: string) => failed(409, { title: "Conflict", detail });

const repositoryItem = (id: string, label: string): Wire<ItemRef> => ({
	id,
	kind: "scm.repository",
	label,
	provider: "GITHUB",
});

/** The monitored repositories, which the choice reads; registered before the practice slug handler. */
const monitoredRepositories = () =>
	http.get("*/workspaces/:workspaceSlug/practices/items", () =>
		HttpResponse.json({
			content: [
				repositoryItem("7", "acme/practices"),
				repositoryItem("8", "acme/handbook"),
				{ ...repositoryItem("9", "acme/retired"), removedAt: "2026-10-01T09:00:00Z" },
			],
			page: 0,
			totalElements: 3,
			totalPages: 1,
		}),
	);

const definition = definitionOf({ name: "Explain the change" });
const editable = wirePractice({ slug: "explain-the-change", definition });
const inRepository = wirePractice({
	slug: "explain-the-change",
	definition,
	editedIn: "REPOSITORY",
	sourceCommit: "4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39",
});
const PRACTICE_SETUP = "/w/acme/admin/practices";
const PRACTICE_LEVEL = `${PRACTICE_SETUP}${stringifySearch(
	detailSearch({ kind: "practice", id: "explain-the-change" }),
)}`;

/** The card. Behind an open drawer level it is outside the accessibility tree, so `hidden` finds it. */
const cardOf = async (hidden = false) =>
	screen.findByRole("region", { name: "Practice repository", hidden }, ROUTE_RENDER_WAIT);

const openSetDialog = async () => {
	const card = await cardOf();
	fireEvent.click(
		await within(card).findByRole("button", { name: "Set practice repository" }, ROUTE_RENDER_WAIT),
	);
	return screen.findByRole("dialog", { name: "Set practice repository" });
};

const chooseRepository = async (dialog: HTMLElement, name: string) => {
	await userEvent.click(within(dialog).getByRole("combobox", { name: "Repository" }));
	await userEvent.click(await screen.findByRole("option", { name }, ROUTE_RENDER_WAIT));
};

/** Changes the setting to another repository, from the card. */
const changeTo = async (card: HTMLElement, name: string, hidden = false) => {
	fireEvent.click(
		await within(card).findByRole("button", { name: "Change", hidden }, ROUTE_RENDER_WAIT),
	);
	const dialog = await screen.findByRole("dialog", { name: "Change practice repository" });
	await chooseRepository(dialog, name);
	fireEvent.click(within(dialog).getByRole("button", { name: "Change practice repository" }));
	return dialog;
};

const openUnset = async (card: HTMLElement, hidden = false) => {
	fireEvent.click(
		await within(card).findByRole("button", { name: "Unset", hidden }, ROUTE_RENDER_WAIT),
	);
	return screen.findByRole("alertdialog", { name: "Unset the practice repository?" });
};

/** Reads everything again, as a return to the window does. */
const readAgain = async (queryClient: QueryClient) =>
	act(async () => queryClient.invalidateQueries());

const confirmMove = async () => {
	fireEvent.click(
		await screen.findByRole("button", { name: "Move to repository" }, ROUTE_RENDER_WAIT),
	);
	const dialog = await screen.findByRole("alertdialog", {
		name: "Move “Explain the change” to the practice repository?",
	});
	fireEvent.click(within(dialog).getByRole("button", { name: "Move to repository" }));
	return dialog;
};

const refusedRepository = failed(400, {
	title: "Invalid request",
	detail: "Choose a repository that this workspace monitors.",
});

const refusedDirectory = failed(400, {
	title: "Validation failed",
	detail: "Some fields need changes. Check your entries and try again.",
	errors: {
		directory: ["is a path relative to the repository root, without ., .. or .git segments"],
	},
});

describe("the practice repository card", () => {
	it("sets the repository once the server takes it, keeps each refusal in the dialog, and a reopened dialog starts fresh", async () => {
		const setting = serve("get", SETTING_URL, empty);
		const saves = serve("put", SETTING_URL, refusedRepository);
		server.use(monitoredRepositories());
		renderRouteAtWithRouter(PRACTICE_SETUP);

		const card = await cardOf();
		await within(card).findByText("Not set", {}, ROUTE_RENDER_WAIT);
		// The page around it renders too: the read of "none" breaks nothing.
		screen.getByRole("heading", { name: "Practice setup" });
		const dialog = await openSetDialog();
		await userEvent.click(within(dialog).getByRole("combobox", { name: "Repository" }));
		// A repository the workspace removed is not one it monitors.
		await screen.findByRole("option", { name: "acme/handbook" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("option", { name: "acme/retired" })).toBeNull();
		await userEvent.click(screen.getByRole("option", { name: "acme/practices" }));

		// A directory that the server would refuse is refused before anything is sent.
		const directory = within(dialog).getByRole("textbox", { name: "Directory" });
		const save = within(dialog).getByRole("button", { name: "Set practice repository" });
		await userEvent.type(directory, ".hephaestus/practices/");
		fireEvent.click(save);
		await waitFor(() => expect(directory.getAttribute("aria-invalid")).toBe("true"));
		expect(within(dialog).getByRole("textbox", { description: /no slash at either end/u })).toBe(
			directory,
		);
		expect(saves.requests).toStrictEqual([]);

		await userEvent.clear(directory);
		await userEvent.type(directory, "practices");
		fireEvent.click(save);
		const alert = await within(dialog).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(alert.textContent).toContain("We could not save the practice repository");
		expect(alert.textContent).toContain("Choose a repository that this workspace monitors.");
		expect(directory.getAttribute("aria-invalid")).not.toBe("true");

		saves.answer = refusedDirectory;
		fireEvent.click(save);
		await waitFor(
			() => expect(directory.getAttribute("aria-invalid")).toBe("true"),
			ROUTE_RENDER_WAIT,
		);
		expect(
			within(dialog).getByRole("textbox", {
				name: "Directory",
				description: /The directory is a path relative to the repository root/u,
			}),
		).toBe(directory);
		// The field says what to change, so the general words of the 400 stay out of the way.
		expect(within(dialog).queryByText(/Some fields need changes/u)).toBeNull();

		saves.answer = signInAgain;
		fireEvent.click(save);
		await dismissConfirmAccess();
		expect(saves.requests).toHaveLength(3);
		expect(screen.queryByRole("dialog", { name: "Set practice repository" })).toBeNull();

		// The request ended with Confirm access: nothing of it is left in the new dialog.
		const retry = await openSetDialog();
		expect(within(retry).queryByRole("alert")).toBeNull();
		const answer = deferred();
		const saved = { ...practiceRepository, directory: "practices" };
		saves.answer = async () => {
			await answer.promise;
			setting.answer = ok(saved);
			return HttpResponse.json(saved);
		};
		await chooseRepository(retry, "acme/practices");
		await userEvent.type(within(retry).getByRole("textbox", { name: "Directory" }), "practices");
		fireEvent.click(within(retry).getByRole("button", { name: "Set practice repository" }));
		// The request runs with the dialog open and busy.
		await within(retry).findByRole("button", { name: "Saving…" });
		answer.resolve();

		await within(card).findByText("acme/practices", {}, ROUTE_RENDER_WAIT);
		within(card).getByText("practices");
		const change = within(card).getByRole("button", { name: "Change", hidden: true });
		// The write replaced Set practice repository, so focus lands on what took its place.
		await waitFor(() => expect(document.activeElement).toBe(change), ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("dialog", { name: /practice repository/u })).toBeNull();

		// The request ended with the dialog: opening it again starts from the saved setting.
		fireEvent.click(change);
		const reopened = await screen.findByRole("dialog", { name: "Change practice repository" });
		expect(within(reopened).queryByRole("alert")).toBeNull();
		expect(
			within(reopened)
				.getByRole("button", { name: "Change practice repository" })
				.getAttribute("aria-disabled"),
		).toBe("true");
		expect(
			within(reopened).getByRole<HTMLInputElement>("textbox", { name: "Directory" }).value,
		).toBe("practices");
		expect(saves.requests.map(({ body }) => body)).toStrictEqual(
			Array.from({ length: 4 }, () => ({ repositoryItemId: "7", directory: "practices" })),
		);
	});

	it("unsets the repository after the admin confirms, and shows an Unset that another admin got to first", async () => {
		const setting = serve("get", SETTING_URL, ok(practiceRepository));
		const unsets = serve("delete", SETTING_URL, () => {
			setting.answer = empty;
			return HttpResponse.json(
				{ title: "Not Found", status: 404, detail: "This workspace has no practice repository." },
				{ status: 404 },
			);
		});
		const { queryClient } = renderRouteAtWithRouter(PRACTICE_SETUP);

		const card = await cardOf();
		const late = await openUnset(card);
		expect(late.textContent).toContain(
			"Every practice edited in acme/practices becomes editable in Hephaestus again",
		);
		expect(unsets.requests).toHaveLength(0);
		fireEvent.click(within(late).getByRole("button", { name: "Unset" }));
		const alert = await within(late).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(alert.textContent).toContain("This workspace has no practice repository.");
		// The card behind the dialog no longer claims the old repository.
		await within(card).findByText("Not set", {}, ROUTE_RENDER_WAIT);
		expect(within(card).queryByText("acme/practices")).toBeNull();
		fireEvent.click(within(late).getByRole("button", { name: "Cancel" }));
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull(), ROUTE_RENDER_WAIT);

		setting.answer = ok(practiceRepository);
		await readAgain(queryClient);
		unsets.answer = () => {
			// The read after the write fails, so only the write's answer can show the card unset.
			setting.answer = failed(502);
			return new HttpResponse(null, { status: 204 });
		};
		fireEvent.click(within(await openUnset(card)).getByRole("button", { name: "Unset" }));
		const set = await within(card).findByRole(
			"button",
			{ name: "Set practice repository" },
			ROUTE_RENDER_WAIT,
		);
		expect(unsets.requests).toHaveLength(2);
		await waitFor(() => expect(document.activeElement).toBe(set), ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(within(card).queryByText("acme/practices")).toBeNull();
	});
});

describe("a change to the setting with a practice open", () => {
	it("makes the practice editable after Change and after Unset, and the dialog keeps its words while the page reloads", async () => {
		const setting = serve("get", SETTING_URL, ok(practiceRepository));
		const reload = deferred();
		const reloading = deferred();
		server.use(monitoredRepositories(), ...practicesHandlers([inRepository]));
		serve("put", SETTING_URL, () => {
			setting.answer = ok(handbook);
			server.use(
				http.get("*/workspaces/:workspaceSlug/practices", async () => {
					reloading.resolve();
					await reload.promise;
					return HttpResponse.json([editable]);
				}),
				...practicesHandlers([editable]),
			);
			return HttpResponse.json(handbook);
		});
		serve("delete", SETTING_URL, () => {
			setting.answer = empty;
			server.use(...practicesHandlers([editable]));
			return new HttpResponse(null, { status: 204 });
		});
		const { queryClient } = renderRouteAtWithRouter(PRACTICE_LEVEL);

		await screen.findByText("Edited in acme/practices", {}, ROUTE_RENDER_WAIT);
		const card = await cardOf(true);
		const dialog = await changeTo(card, "acme/handbook", true);
		// The answer is in the cache, but the reload still runs: the dialog says what it said.
		await reloading.promise;
		await within(dialog).findByRole("button", { name: "Saving…" }, ROUTE_RENDER_WAIT);
		expect(dialog.textContent).toContain("Practices edited in acme/practices move back");
		expect(dialog.textContent).not.toContain("Choose another repository or directory first");
		reload.resolve();
		await waitFor(
			() => expect(screen.queryByRole("dialog", { name: "Change practice repository" })).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
		await screen.findByRole("link", { name: "Edit practice" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByText(/^Edited in acme/u)).toBeNull();
		// The practice can move to the new repository from here.
		screen.getByText(/Move it to acme\/handbook/u);

		server.use(...practicesHandlers([inRepository]));
		await readAgain(queryClient);
		await screen.findByText("Edited in acme/handbook", {}, ROUTE_RENDER_WAIT);
		fireEvent.click(within(await openUnset(card, true)).getByRole("button", { name: "Unset" }));
		await screen.findByRole("link", { name: "Edit practice" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Edited in acme/handbook")).toBeNull();
	});
});

describe("moving a practice to the practice repository", () => {
	const MOVING = { name: "Moving it to the repository…" };

	it("waits for a practice repository, keeps each refusal in the dialog, then shows the practice read-only", async () => {
		const setting = serve("get", SETTING_URL, empty);
		server.use(...practicesHandlers([editable]));
		const moves = serve(
			"put",
			EDITED_IN_URL,
			failed(422, {
				detail: "The folder is not a valid practice.",
				problems: [
					{
						file: "practice.md",
						line: 3,
						column: 7,
						code: "MISSING_KEY",
						message: "Name a kind of work.",
					},
					{ file: "notes.txt", code: "UNKNOWN_FILE", message: "Remove this file." },
				],
			}),
		);
		const { queryClient } = renderRouteAtWithRouter(PRACTICE_LEVEL);

		const unavailable = await screen.findByRole(
			"button",
			{ name: "Move to repository" },
			ROUTE_RENDER_WAIT,
		);
		expect(unavailable.getAttribute("aria-disabled")).toBe("true");
		fireEvent.click(unavailable);
		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(screen.getByRole("link", { name: "practice repository" }).getAttribute("href")).toBe(
			`${PRACTICE_SETUP}#practice-repository`,
		);

		setting.answer = ok(practiceRepository);
		await readAgain(queryClient);
		await waitFor(() =>
			expect(
				screen.getByRole("button", { name: "Move to repository" }).getAttribute("aria-disabled"),
			).toBeNull(),
		);
		const dialog = await confirmMove();
		expect(dialog.textContent).toContain(".hephaestus/practices/explain-the-change/");
		const invalid = await within(dialog).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(invalid.textContent).toContain("We could not move it to the repository");
		expect(invalid.textContent).toContain("The folder is not a valid practice.");
		const problems = within(
			within(invalid).getByRole("list", { name: "Problems in the folder" }),
		).getAllByRole("listitem");
		expect(problems.map((problem) => problem.textContent)).toStrictEqual([
			"practice.md, line 3, column 7: Name a kind of work.",
			"notes.txt: Remove this file.",
		]);
		// The practice stays editable here, and the dialog stays to try again.
		screen.getByText("Edited in Hephaestus");

		moves.answer = refusal("The default branch has no folder for this practice.");
		fireEvent.click(within(dialog).getByRole("button", { name: "Move to repository" }));
		await within(dialog).findByText(
			"The default branch has no folder for this practice.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(within(within(dialog).getByRole("alert")).queryByRole("list")).toBeNull();
		screen.getByText("Edited in Hephaestus");

		moves.answer = signInAgain;
		fireEvent.click(within(dialog).getByRole("button", { name: "Move to repository" }));
		await dismissConfirmAccess();
		expect(moves.requests).toHaveLength(3);
		expect(screen.queryByRole("alertdialog")).toBeNull();
		screen.getByText("Edited in Hephaestus");

		const answer = deferred();
		moves.answer = async () => {
			await answer.promise;
			server.use(...practicesHandlers([inRepository]));
			return new HttpResponse(null, { status: 204 });
		};
		const retry = await confirmMove();
		await within(retry).findByRole("button", MOVING);
		expect(within(retry).queryByRole("alert")).toBeNull();
		expect(within(retry).getByRole("button", { name: "Cancel" })).toHaveProperty("disabled", true);
		answer.resolve();

		// The practice reloads as edited in the repository, which closes the dialog onto the way back.
		await screen.findByText("Edited in acme/practices", {}, ROUTE_RENDER_WAIT);
		const back = await screen.findByRole("button", { name: "Edit in Hephaestus" });
		await waitFor(() => expect(document.activeElement).toBe(back), ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(screen.queryByRole("link", { name: "Edit practice" })).toBeNull();
		expect(screen.queryByRole("button", { name: "Move to repository" })).toBeNull();
		expect(moves.requests).toHaveLength(4);
		for (const { url, body } of moves.requests) {
			expect(url.pathname).toMatch(/\/practices\/explain-the-change\/edited-in$/u);
			expect(body).toStrictEqual({ editedIn: "REPOSITORY" });
		}

		// Someone edits it in Hephaestus again; the reader closes the practice and opens it again.
		server.use(...practicesHandlers([editable]));
		fireEvent.keyDown(document.body, { key: "Escape" });
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull(), ROUTE_RENDER_WAIT);
		fireEvent.click(
			await screen.findByRole("link", { name: "Explain the change" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByText("Edited in Hephaestus", {}, ROUTE_RENDER_WAIT);
		// The request ended with the dialog: nothing reopens its confirmation.
		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(moves.requests).toHaveLength(4);

		// The practice is edited in the repository already, so a refused move has nothing left to do.
		moves.answer = () => {
			server.use(...practicesHandlers([inRepository]));
			return HttpResponse.json(
				{ status: 409, detail: "This practice is edited in the practice repository already." },
				{ status: 409 },
			);
		};
		await confirmMove();
		await screen.findByText("Edited in acme/practices", {}, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull(), ROUTE_RENDER_WAIT);
		screen.getByRole("button", { name: "Edit in Hephaestus" });
	});

	it("ends with the level that asked for it: a late answer asks for nothing and says nothing in a later move", async () => {
		serve("get", SETTING_URL, ok(practiceRepository));
		server.use(...practicesHandlers([editable]));
		const answers = [deferred(), deferred(), deferred()] as const;
		const late = [signInAgain, refusal("The earlier move was refused."), empty] as const;
		const moves = serve("put", EDITED_IN_URL, empty);
		const { router, queryClient } = renderRouteAtWithRouter(PRACTICE_LEVEL);
		const move = async (attempt: 0 | 1 | 2) => {
			moves.answer = async (request) => {
				await answers[attempt].promise;
				return late[attempt](request);
			};
			await screen.findByText("Edited in Hephaestus", {}, ROUTE_RENDER_WAIT);
			const dialog = await confirmMove();
			await within(dialog).findByRole("button", MOVING);
			await waitFor(() => expect(moves.requests).toHaveLength(attempt + 1), ROUTE_RENDER_WAIT);
			return dialog;
		};
		// The reader leaves, as with the browser's Back, while the move runs.
		const leave = async () => {
			await act(async () => router.navigate({ href: PRACTICE_SETUP }));
			await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull(), ROUTE_RENDER_WAIT);
		};

		await move(0);
		await leave();
		answers[0].resolve();
		// Once the answer has been handled, nothing asks the reader to sign in again.
		await waitFor(() => expect(queryClient.isMutating()).toBe(0), ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("dialog", { name: "Confirm access" })).toBeNull();

		await act(async () => router.navigate({ href: PRACTICE_LEVEL }));
		await move(1);
		await leave();
		await act(async () => router.navigate({ href: PRACTICE_LEVEL }));
		const dialog = await move(2);
		// The earlier move's refusal arrives while the later one runs: the later dialog stays busy.
		answers[1].resolve();
		await waitFor(() => expect(queryClient.isMutating()).toBe(1), ROUTE_RENDER_WAIT);
		within(dialog).getByRole("button", MOVING);
		expect(within(dialog).queryByRole("alert")).toBeNull();

		server.use(...practicesHandlers([inRepository]));
		answers[2].resolve();
		await screen.findByText("Edited in acme/practices", {}, ROUTE_RENDER_WAIT);
	});
});

const syncNow = async (card: HTMLElement) => {
	const button = await within(card).findByRole("button", { name: "Sync now" }, ROUTE_RENDER_WAIT);
	button.focus();
	fireEvent.click(button);
};

describe("syncing the practice repository", () => {
	const COMMIT = "4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39";
	const report: Wire<PracticeRepositorySync> = {
		commit: COMMIT,
		syncedAt: "2026-10-01T09:00:00Z",
		problems: [],
		practices: [
			{ slug: "explain-the-change", status: "CREATED", problems: [], untried: true },
			{
				slug: "describe-the-ui",
				status: "INVALID",
				problems: [{ file: "notes.txt", code: "UNKNOWN_FILE", message: "Remove this file." }],
				untried: false,
			},
		],
	};
	const REPORT = "1 created and 1 invalid. 1 in use without a trial.";
	const synced = { ...practiceRepository, lastSync: report };
	const FETCH_FAILED = "The practice repository cannot be fetched now. Try again later.";

	it("shows the running sync, its report and what it changed, and keeps the report beside a later failure", async () => {
		const queryClient = testQueryClient();
		const guidance = {
			...getPracticeGuidanceOptions({
				path: { workspaceSlug: "acme", practiceSlug: "explain-the-change" },
			}),
			staleTime: 30_000,
		};
		queryClient.setQueryData(
			guidance.queryKey,
			wireGuidance("explain-the-change", "Earlier guide"),
		);
		const setting = serve("get", SETTING_URL, ok(practiceRepository));
		server.use(...practicesHandlers([inRepository]));
		// After the practice handlers, so that these answers win.
		const listed = serve("get", "*/workspaces/:workspaceSlug/practices", ok([]));
		const answer = deferred();
		const syncs = serve("post", SYNC_URL, async () => {
			await answer.promise;
			listed.answer = ok([inRepository]);
			setting.answer = ok(synced);
			return HttpResponse.json(report);
		});
		serve(
			"get",
			"*/workspaces/:workspaceSlug/practices/:practiceSlug/guidance",
			ok(wireGuidance("explain-the-change", "Synced guide")),
		);
		const releases = serve("get", "*/workspaces/:workspaceSlug/practices/releases", ok([]));
		renderRouteAtWithRouter(PRACTICE_SETUP, queryClient);

		const card = await cardOf();
		await within(card).findByText("Not synced yet", {}, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(releases.requests).toHaveLength(1), ROUTE_RENDER_WAIT);
		await waitFor(() => expect(listed.requests).not.toHaveLength(0));
		expect(screen.queryByRole("link", { name: "Explain the change" })).toBeNull();
		await syncNow(card);
		const syncing = await within(card).findByRole("button", { name: "Syncing…" });
		expect(syncing.getAttribute("aria-disabled")).toBe("true");
		// The card stays usable while the sync runs.
		expect(
			within(card).getByRole("button", { name: "Change" }).getAttribute("aria-disabled"),
		).toBeNull();
		answer.resolve();
		await within(card).findByText(REPORT, {}, ROUTE_RENDER_WAIT);
		expect(card.textContent).toContain("at commit 4f2a9c1");
		// The practice list, the guide and the catalog updates reload with what the sync changed.
		await screen.findByRole("link", { name: "Explain the change" }, ROUTE_RENDER_WAIT);
		await screen.findByText("Practice repository sync finished", {}, ROUTE_RENDER_WAIT);
		expect(releases.requests).toHaveLength(2);
		await waitFor(() => expect(queryClient.isMutating()).toBe(0), ROUTE_RENDER_WAIT);
		await expect(queryClient.query(guidance)).resolves.toMatchObject({
			guide: { markdown: "Synced guide" },
		});
		expect(syncs.requests).toHaveLength(1);

		syncs.answer = refusal("Another sync finished while the folders were read. Sync again.");
		await syncNow(card);
		const refused = await within(card).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(refused.textContent).toContain("We could not sync the practice repository");
		expect(refused.textContent).toContain(
			"Another sync finished while the folders were read. Sync again.",
		);
		// The last report stays: the refused sync changed nothing.
		within(card).getByText(REPORT);

		// Without a usable answer, nobody can call the sync refused.
		syncs.answer = failed(502);
		await syncNow(card);
		await within(card).findByText("We do not know if the sync ran", {}, ROUTE_RENDER_WAIT);
		expect(within(card).queryByText("We could not sync the practice repository")).toBeNull();
		within(card).getByRole("button", { name: "Sync now" });

		// A practice of the report links to its level, and a folder with no practice stays plain.
		fireEvent.click(within(card).getByRole("button", { name: "Report by folder" }));
		within(card).getByRole("heading", { name: "Invalid 1" });
		expect(within(card).queryByRole("link", { name: "describe-the-ui" })).toBeNull();
		within(card).getByText("describe-the-ui");
		expect(
			within(card).getByRole("list", { name: "Problems in describe-the-ui" }).textContent,
		).toBe("notes.txt: Remove this file.");
		const link = await within(card).findByRole(
			"link",
			{ name: "explain-the-change" },
			ROUTE_RENDER_WAIT,
		);
		expect(link.getAttribute("href")).toBe(PRACTICE_LEVEL);
		fireEvent.click(link);
		await screen.findByText("Edited in acme/practices", {}, ROUTE_RENDER_WAIT);
	});

	it("keeps a failure on the card only while the setting it was sent for stands", async () => {
		const setting = serve("get", SETTING_URL, ok(practiceRepository));
		const syncs = serve("post", SYNC_URL, failed(500));
		server.use(monitoredRepositories());
		serve("put", SETTING_URL, () => {
			setting.answer = ok(practiceRepository);
			return HttpResponse.json(practiceRepository);
		});
		const { queryClient } = renderRouteAtWithRouter(PRACTICE_SETUP);

		// Automation synced after this page read the setting: its report says nothing of this sync.
		const card = await cardOf();
		await within(card).findByText("Not synced yet", {}, ROUTE_RENDER_WAIT);
		setting.answer = ok(synced);
		await syncNow(card);
		await within(card).findByText("We do not know if the sync ran", {}, ROUTE_RENDER_WAIT);
		within(card).getByText(REPORT);

		// Another admin changes the repository.
		syncs.answer = refusal(FETCH_FAILED);
		await syncNow(card);
		await within(card).findByText(FETCH_FAILED, {}, ROUTE_RENDER_WAIT);
		setting.answer = ok(handbook);
		await readAgain(queryClient);
		await within(card).findByText("acme/handbook", {}, ROUTE_RENDER_WAIT);
		expect(within(card).queryByRole("alert")).toBeNull();

		// This admin changes it.
		await syncNow(card);
		await within(card).findByText(FETCH_FAILED, {}, ROUTE_RENDER_WAIT);
		await changeTo(card, "acme/practices");
		await within(card).findByText("acme/practices", {}, ROUTE_RENDER_WAIT);
		expect(within(card).queryByRole("alert")).toBeNull();

		// Another admin unsets it while the sync runs: the card has no place left for the reason.
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull(), ROUTE_RENDER_WAIT);
		syncs.answer = () => {
			setting.answer = empty;
			return HttpResponse.json(
				{ status: 409, detail: "This workspace has no practice repository." },
				{ status: 409 },
			);
		};
		await syncNow(card);
		await screen.findByText("This workspace has no practice repository.", {}, ROUTE_RENDER_WAIT);
		screen.getByText("We could not sync the practice repository");
		// Sync now left with the setting, so focus goes to the action that is left.
		const setAgain = within(card).getByRole("button", { name: "Set practice repository" });
		await waitFor(() => expect(document.activeElement).toBe(setAgain));
	});

	it("tells the answer of a sync apart from a setting saved meanwhile, and in a message once the card is gone", async () => {
		const setting = serve("get", SETTING_URL, ok(practiceRepository));
		server.use(monitoredRepositories());
		const saves = serve("put", SETTING_URL, () => {
			setting.answer = ok(handbook);
			return HttpResponse.json(handbook);
		});
		const syncs = serve("post", SYNC_URL, failed(500));
		const answerLater = (response: Answer) => {
			const answer = deferred();
			syncs.answer = async (request) => {
				await answer.promise;
				return response(request);
			};
			return answer;
		};
		const { router, queryClient } = renderRouteAtWithRouter(PRACTICE_SETUP);
		const mutating = async (count: number) =>
			waitFor(() => expect(queryClient.isMutating()).toBe(count), ROUTE_RENDER_WAIT);

		const first = answerLater(() => {
			// The read after the answer fails, so only the answer could put its report on the card.
			setting.answer = failed(502);
			return HttpResponse.json(report);
		});
		const card = await cardOf();
		await syncNow(card);
		await waitFor(() => expect(syncs.requests).toHaveLength(1), ROUTE_RENDER_WAIT);
		await changeTo(card, "acme/handbook");
		await within(card).findByText("acme/handbook", {}, ROUTE_RENDER_WAIT);
		await mutating(1);

		// The sync under the old setting answers: the one under the new setting still runs.
		const second = answerLater(refusal("The folders changed while they were read."));
		await syncNow(card);
		await waitFor(() => expect(syncs.requests).toHaveLength(2), ROUTE_RENDER_WAIT);
		first.resolve();
		await mutating(1);
		within(card).getByRole("button", { name: "Syncing…" });
		within(card).getByText("Not synced yet");
		expect(card.textContent).not.toContain("at commit 4f2a9c1");

		// The refusal of a replaced setting is said in a message, not on the card.
		setting.answer = ok(handbook);
		saves.answer = () => {
			setting.answer = ok(practiceRepository);
			return HttpResponse.json(practiceRepository);
		};
		await changeTo(card, "acme/practices");
		await within(card).findByText("acme/practices", {}, ROUTE_RENDER_WAIT);
		await mutating(1);
		second.resolve();
		await screen.findByText("We could not sync the practice repository", {}, ROUTE_RENDER_WAIT);
		screen.getByText("The folders changed while they were read.");
		await mutating(0);
		expect(within(card).queryByRole("alert")).toBeNull();
		within(card).getByRole("button", { name: "Sync now" });

		const third = answerLater(refusal(FETCH_FAILED));
		await syncNow(card);
		await waitFor(() => expect(syncs.requests).toHaveLength(3), ROUTE_RENDER_WAIT);
		await act(async () => router.navigate({ href: `${PRACTICE_SETUP}/releases` }));
		await waitFor(
			() => expect(screen.queryByRole("region", { name: "Practice repository" })).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
		third.resolve();
		await screen.findByText(FETCH_FAILED, {}, ROUTE_RENDER_WAIT);
	});
});
