import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import { getPracticeGuidanceOptions } from "@/api/@tanstack/react-query.gen";
import type {
	ItemRef,
	PracticeRepository,
	PracticeRepositorySync,
	ProblemDetail,
} from "@/api/types.gen";
import { definitionOf } from "@/areas/practices/admin/practice-editor/fixtures";
import { detailSearch } from "@/components/layout/detail-drawer/detail-stack";
import type { Wire } from "@/lib/dates";
import { problemType } from "@/lib/problem-detail";
import { stringifySearch } from "@/lib/router-search";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";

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

const servedRepository = (repository: Wire<PracticeRepository> | null) =>
	http.get(SETTING_URL, () =>
		repository === null ? new HttpResponse(null, { status: 204 }) : HttpResponse.json(repository),
	);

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

const stepUpRequired = () =>
	HttpResponse.json(
		{
			title: "Confirm access",
			status: 403,
			detail: "This action requires a recent sign-in. Sign in again to confirm access.",
			type: problemType("step-up-required"),
			maxAgeSeconds: 300,
		} satisfies ProblemDetail,
		{ status: 403 },
	);

const VALIDATION_FAILED = {
	title: "Validation failed",
	status: 400,
	detail: "Some fields need changes. Check your entries and try again.",
} satisfies ProblemDetail;

const definition = definitionOf({ name: "Explain the change" });
const editable = wirePractice({ slug: "explain-the-change", definition });
const inRepository = wirePractice({
	slug: "explain-the-change",
	definition,
	editedIn: "REPOSITORY",
	sourceCommit: "4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39",
});
const PRACTICE_LEVEL = `/w/acme/admin/practices${stringifySearch(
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

/** Closes Confirm access, as a reader who does not sign in again now. */
const dismissConfirmAccess = async () => {
	const confirm = await screen.findByRole("dialog", { name: "Confirm access" }, ROUTE_RENDER_WAIT);
	fireEvent.click(within(confirm).getByRole("button", { name: "Close" }));
	await waitFor(
		async () => expect(screen.queryByRole("dialog", { name: "Confirm access" })).toBeNull(),
		ROUTE_RENDER_WAIT,
	);
};

describe("the practice repository card", () => {
	it("shows a workspace without one as not set, from the server's empty 204", async () => {
		server.use(servedRepository(null));

		renderRouteAt("/w/acme/admin/practices");
		const card = await cardOf();
		await within(card).findByText("Not set", {}, ROUTE_RENDER_WAIT);
		within(card).getByRole("button", { name: "Set practice repository" });
		// The page around it renders too: the read of "none" breaks nothing.
		screen.getByRole("heading", { name: "Practice setup" });
	});

	it("sets the repository, refreshes the card, and a reopened dialog starts fresh", async () => {
		const sent: unknown[] = [];
		const answer = deferred();
		const saved = { ...practiceRepository, directory: "practices" };
		server.use(
			servedRepository(null),
			monitoredRepositories(),
			http.put(SETTING_URL, async ({ request }) => {
				sent.push(await request.json());
				await answer.promise;
				server.use(servedRepository(saved));
				return HttpResponse.json(saved);
			}),
		);

		renderRouteAt("/w/acme/admin/practices");
		const card = await cardOf();
		const dialog = await openSetDialog();
		await userEvent.click(within(dialog).getByRole("combobox", { name: "Repository" }));
		// A repository the workspace removed is not one it monitors.
		await screen.findByRole("option", { name: "acme/handbook" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("option", { name: "acme/retired" })).toBeNull();
		await userEvent.click(screen.getByRole("option", { name: "acme/practices" }));
		await userEvent.type(within(dialog).getByRole("textbox", { name: "Directory" }), "practices");
		fireEvent.click(within(dialog).getByRole("button", { name: "Set practice repository" }));

		await waitFor(
			async () => expect(sent).toStrictEqual([{ repositoryItemId: "7", directory: "practices" }]),
			ROUTE_RENDER_WAIT,
		);
		// The request runs with the dialog open and busy.
		await within(dialog).findByRole("button", { name: "Saving…" });
		answer.resolve();

		await within(card).findByText("acme/practices", {}, ROUTE_RENDER_WAIT);
		within(card).getByText("practices");
		const change = within(card).getByRole("button", { name: "Change" });
		// The write replaced Set practice repository, so focus lands on what took its place.
		await waitFor(async () => expect(document.activeElement).toBe(change), ROUTE_RENDER_WAIT);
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
		expect(sent).toHaveLength(1);
	});

	it("keeps the server's reason for a refused repository in the dialog", async () => {
		server.use(
			servedRepository(null),
			monitoredRepositories(),
			http.put(SETTING_URL, () =>
				HttpResponse.json(
					{
						title: "Invalid request",
						status: 400,
						detail: "Choose a repository that this workspace monitors.",
					} satisfies ProblemDetail,
					{ status: 400 },
				),
			),
		);

		renderRouteAt("/w/acme/admin/practices");
		const dialog = await openSetDialog();
		await chooseRepository(dialog, "acme/practices");
		fireEvent.click(within(dialog).getByRole("button", { name: "Set practice repository" }));

		const refusal = await within(dialog).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(refusal.textContent).toContain("We could not save the practice repository");
		expect(refusal.textContent).toContain("Choose a repository that this workspace monitors.");
	});

	it("marks the directory with the server's words when a 400 names it", async () => {
		server.use(
			servedRepository(null),
			monitoredRepositories(),
			http.put(SETTING_URL, () =>
				HttpResponse.json(
					{
						...VALIDATION_FAILED,
						errors: {
							directory: [
								"is a path relative to the repository root, without ., .. or .git segments",
							],
						},
					} satisfies ProblemDetail,
					{ status: 400 },
				),
			),
		);

		renderRouteAt("/w/acme/admin/practices");
		const dialog = await openSetDialog();
		await chooseRepository(dialog, "acme/practices");
		const directory = within(dialog).getByRole("textbox", { name: "Directory" });
		await userEvent.type(directory, "practices");
		fireEvent.click(within(dialog).getByRole("button", { name: "Set practice repository" }));

		await waitFor(
			async () => expect(directory.getAttribute("aria-invalid")).toBe("true"),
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
	});

	it("refuses a directory the server would refuse before it sends anything", async () => {
		let requests = 0;
		server.use(
			servedRepository(null),
			monitoredRepositories(),
			http.put(SETTING_URL, () => {
				requests += 1;
				return HttpResponse.json(practiceRepository);
			}),
		);

		renderRouteAt("/w/acme/admin/practices");
		const dialog = await openSetDialog();
		await chooseRepository(dialog, "acme/practices");
		const directory = within(dialog).getByRole("textbox", { name: "Directory" });
		await userEvent.type(directory, ".hephaestus/practices/");
		fireEvent.click(within(dialog).getByRole("button", { name: "Set practice repository" }));

		await waitFor(
			async () => expect(directory.getAttribute("aria-invalid")).toBe("true"),
			ROUTE_RENDER_WAIT,
		);
		expect(within(dialog).getByRole("textbox", { description: /no slash at either end/u })).toBe(
			directory,
		);
		expect(requests).toBe(0);
	});

	it("asks for a recent sign-in after one request, then sets it on a fresh try", async () => {
		let requests = 0;
		server.use(
			servedRepository(null),
			monitoredRepositories(),
			http.put(
				SETTING_URL,
				() => {
					requests += 1;
					return stepUpRequired();
				},
				{ once: true },
			),
			http.put(SETTING_URL, () => {
				requests += 1;
				server.use(servedRepository(practiceRepository));
				return HttpResponse.json(practiceRepository);
			}),
		);

		renderRouteAt("/w/acme/admin/practices");
		const card = await cardOf();
		const dialog = await openSetDialog();
		await chooseRepository(dialog, "acme/practices");
		fireEvent.click(within(dialog).getByRole("button", { name: "Set practice repository" }));

		await dismissConfirmAccess();
		expect(requests).toBe(1);
		expect(screen.queryByRole("dialog", { name: "Set practice repository" })).toBeNull();

		const retry = await openSetDialog();
		// The request ended with Confirm access: nothing of it is left in the new dialog.
		expect(within(retry).queryByRole("alert")).toBeNull();
		await chooseRepository(retry, "acme/practices");
		fireEvent.click(within(retry).getByRole("button", { name: "Set practice repository" }));

		await within(card).findByText("acme/practices", {}, ROUTE_RENDER_WAIT);
		expect(requests).toBe(2);
		await waitFor(
			async () => expect(screen.queryByRole("dialog", { name: /practice repository/u })).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
	});

	it("unsets the repository after the admin confirms, and refreshes the card", async () => {
		let deletes = 0;
		server.use(
			servedRepository(practiceRepository),
			http.delete(SETTING_URL, () => {
				deletes += 1;
				// The read after the write fails, so only the write's answer can show the card unset.
				server.use(
					http.get(SETTING_URL, () =>
						HttpResponse.json({ title: "Bad Gateway", status: 502 } satisfies ProblemDetail, {
							status: 502,
						}),
					),
				);
				return new HttpResponse(null, { status: 204 });
			}),
		);

		renderRouteAt("/w/acme/admin/practices");
		const card = await cardOf();
		fireEvent.click(await within(card).findByRole("button", { name: "Unset" }, ROUTE_RENDER_WAIT));
		const dialog = await screen.findByRole("alertdialog", {
			name: "Unset the practice repository?",
		});
		expect(dialog.textContent).toContain(
			"Every practice edited in acme/practices becomes editable in Hephaestus again",
		);
		expect(deletes).toBe(0);
		fireEvent.click(within(dialog).getByRole("button", { name: "Unset" }));

		const set = await within(card).findByRole(
			"button",
			{ name: "Set practice repository" },
			ROUTE_RENDER_WAIT,
		);
		expect(deletes).toBe(1);
		await waitFor(async () => expect(document.activeElement).toBe(set), ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(within(card).queryByText("acme/practices")).toBeNull();
	});

	it("shows an Unset that another admin got to first as it now is", async () => {
		server.use(
			servedRepository(practiceRepository),
			http.delete(SETTING_URL, () => {
				server.use(servedRepository(null));
				return HttpResponse.json(
					{
						title: "Not Found",
						status: 404,
						detail: "This workspace has no practice repository.",
					} satisfies ProblemDetail,
					{ status: 404 },
				);
			}),
		);

		renderRouteAt("/w/acme/admin/practices");
		const card = await cardOf();
		fireEvent.click(await within(card).findByRole("button", { name: "Unset" }, ROUTE_RENDER_WAIT));
		const dialog = await screen.findByRole("alertdialog", {
			name: "Unset the practice repository?",
		});
		fireEvent.click(within(dialog).getByRole("button", { name: "Unset" }));

		const refusal = await within(dialog).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(refusal.textContent).toContain("This workspace has no practice repository.");
		// The card behind the dialog no longer claims the old repository.
		await within(card).findByText("Not set", {}, ROUTE_RENDER_WAIT);
		expect(within(card).queryByText("acme/practices")).toBeNull();
	});
});

describe("a change to the setting with a practice open", () => {
	beforeEach(() => {
		server.use(...practicesHandlers([inRepository]), servedRepository(practiceRepository));
	});

	it("makes an open practice edited in the repository editable after Unset", async () => {
		server.use(
			http.delete(SETTING_URL, () => {
				server.use(...practicesHandlers([editable]), servedRepository(null));
				return new HttpResponse(null, { status: 204 });
			}),
		);

		renderRouteAt(PRACTICE_LEVEL);
		await screen.findByText("Edited in acme/practices", {}, ROUTE_RENDER_WAIT);
		const card = await cardOf(true);
		fireEvent.click(within(card).getByRole("button", { name: "Unset", hidden: true }));
		const dialog = await screen.findByRole("alertdialog", {
			name: "Unset the practice repository?",
		});
		fireEvent.click(within(dialog).getByRole("button", { name: "Unset" }));

		await screen.findByRole("link", { name: "Edit practice" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Edited in acme/practices")).toBeNull();
	});

	it("makes an open practice edited in the old repository editable after Change", async () => {
		const handbook = {
			...practiceRepository,
			repositoryItemId: "8",
			nameWithOwner: "acme/handbook",
		};
		server.use(
			monitoredRepositories(),
			http.put(SETTING_URL, () => {
				server.use(...practicesHandlers([editable]), servedRepository(handbook));
				return HttpResponse.json(handbook);
			}),
		);

		renderRouteAt(PRACTICE_LEVEL);
		await screen.findByText("Edited in acme/practices", {}, ROUTE_RENDER_WAIT);
		const card = await cardOf(true);
		fireEvent.click(within(card).getByRole("button", { name: "Change", hidden: true }));
		const dialog = await screen.findByRole("dialog", { name: "Change practice repository" });
		await chooseRepository(dialog, "acme/handbook");
		fireEvent.click(within(dialog).getByRole("button", { name: "Change practice repository" }));

		await screen.findByRole("link", { name: "Edit practice" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Edited in acme/practices")).toBeNull();
		// The practice can move to the new repository from here.
		screen.getByText(/Move it to acme\/handbook/u);
	});
});

describe("changing the practice repository", () => {
	it("keeps the dialog's words about the old repository while the save reloads the page", async () => {
		const handbook = {
			...practiceRepository,
			repositoryItemId: "8",
			nameWithOwner: "acme/handbook",
		};
		const reload = deferred();
		const reloading = deferred();
		server.use(
			monitoredRepositories(),
			...practicesHandlers([editable]),
			servedRepository(practiceRepository),
			http.put(SETTING_URL, () => {
				server.use(
					servedRepository(handbook),
					http.get("*/workspaces/:workspaceSlug/practices", async () => {
						reloading.resolve();
						await reload.promise;
						return HttpResponse.json([editable]);
					}),
				);
				return HttpResponse.json(handbook);
			}),
		);

		renderRouteAt("/w/acme/admin/practices");
		const card = await cardOf();
		fireEvent.click(await within(card).findByRole("button", { name: "Change" }, ROUTE_RENDER_WAIT));
		const dialog = await screen.findByRole("dialog", { name: "Change practice repository" });
		await chooseRepository(dialog, "acme/handbook");
		fireEvent.click(within(dialog).getByRole("button", { name: "Change practice repository" }));

		// The answer is in the cache, but the reload still runs: the dialog says what it said.
		await reloading.promise;
		await within(dialog).findByRole("button", { name: "Saving…" }, ROUTE_RENDER_WAIT);
		expect(dialog.textContent).toContain("Practices edited in acme/practices move back");
		expect(dialog.textContent).not.toContain("Choose another repository or directory first");
		reload.resolve();
		await waitFor(
			async () =>
				expect(screen.queryByRole("dialog", { name: "Change practice repository" })).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
	});
});

describe("moving a practice to the practice repository", () => {
	beforeEach(() => {
		server.use(...practicesHandlers([editable]), servedRepository(practiceRepository));
	});

	it("sends the move, then shows the practice read-only, and a later move back reopens nothing", async () => {
		const sent: { practiceSlug: unknown; body: unknown }[] = [];
		const answer = deferred();
		server.use(
			http.put(EDITED_IN_URL, async ({ params, request }) => {
				sent.push({ practiceSlug: params.practiceSlug, body: await request.json() });
				await answer.promise;
				server.use(...practicesHandlers([inRepository]));
				return new HttpResponse(null, { status: 204 });
			}),
		);

		renderRouteAt(PRACTICE_LEVEL);
		await screen.findByText("Edited in Hephaestus", {}, ROUTE_RENDER_WAIT);
		const dialog = await confirmMove();
		expect(dialog.textContent).toContain(".hephaestus/practices/explain-the-change/");

		await waitFor(
			async () =>
				expect(sent).toStrictEqual([
					{ practiceSlug: "explain-the-change", body: { editedIn: "REPOSITORY" } },
				]),
			ROUTE_RENDER_WAIT,
		);
		await within(dialog).findByRole("button", { name: "Moving it to the repository…" });
		expect(within(dialog).getByRole("button", { name: "Cancel" })).toHaveProperty("disabled", true);
		answer.resolve();

		// The practice reloads as edited in the repository, which closes the dialog onto the way back.
		await screen.findByText("Edited in acme/practices", {}, ROUTE_RENDER_WAIT);
		const back = screen.getByRole("button", { name: "Edit in Hephaestus" });
		await waitFor(async () => expect(document.activeElement).toBe(back), ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(screen.queryByRole("link", { name: "Edit practice" })).toBeNull();
		expect(screen.queryByRole("button", { name: "Move to repository" })).toBeNull();

		// Someone edits it in Hephaestus again; the reader closes the practice and opens it again.
		server.use(...practicesHandlers([editable]));
		fireEvent.keyDown(document.body, { key: "Escape" });
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull(), ROUTE_RENDER_WAIT);
		fireEvent.click(
			await screen.findByRole("link", { name: "Explain the change" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByText("Edited in Hephaestus", {}, ROUTE_RENDER_WAIT);
		// The request ended with the dialog: nothing reopens its confirmation.
		expect(screen.queryByRole("alertdialog")).toBeNull();
		screen.getByRole("button", { name: "Move to repository" });
		expect(sent).toHaveLength(1);
	});

	it("lists each problem of an invalid folder in the dialog", async () => {
		server.use(
			http.put(EDITED_IN_URL, () =>
				HttpResponse.json(
					{
						title: "Unprocessable Entity",
						status: 422,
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
					} satisfies ProblemDetail,
					{ status: 422 },
				),
			),
		);

		renderRouteAt(PRACTICE_LEVEL);
		const dialog = await confirmMove();

		const refusal = await within(dialog).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(refusal.textContent).toContain("We could not move it to the repository");
		expect(refusal.textContent).toContain("The folder is not a valid practice.");
		const problems = within(
			within(refusal).getByRole("list", { name: "Problems in the folder" }),
		).getAllByRole("listitem");
		expect(problems.map((problem) => problem.textContent)).toStrictEqual([
			"practice.md, line 3, column 7: Name a kind of work.",
			"notes.txt: Remove this file.",
		]);
		// The practice stays editable here, and the dialog stays to try again.
		within(dialog).getByRole("button", { name: "Move to repository" });
		screen.getByText("Edited in Hephaestus");
	});

	it("shows the reason of a conflict in the dialog", async () => {
		server.use(
			http.put(EDITED_IN_URL, () =>
				HttpResponse.json(
					{
						title: "Conflict",
						status: 409,
						detail: "The default branch has no folder for this practice.",
					} satisfies ProblemDetail,
					{ status: 409 },
				),
			),
		);

		renderRouteAt(PRACTICE_LEVEL);
		const dialog = await confirmMove();

		const refusal = await within(dialog).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(refusal.textContent).toContain("The default branch has no folder for this practice.");
		expect(within(refusal).queryByRole("list")).toBeNull();
		screen.getByText("Edited in Hephaestus");
	});

	it("closes the dialog when the practice is edited in the repository already", async () => {
		server.use(
			http.put(EDITED_IN_URL, () => {
				server.use(...practicesHandlers([inRepository]));
				return HttpResponse.json(
					{
						title: "Conflict",
						status: 409,
						detail: "This practice is edited in the practice repository already.",
					},
					{ status: 409 },
				);
			}),
		);

		renderRouteAt(PRACTICE_LEVEL);
		await screen.findByText("Edited in Hephaestus", {}, ROUTE_RENDER_WAIT);
		await confirmMove();

		// Nothing is left to do: the dialog closes onto the read-only practice, with no refusal.
		await screen.findByText("Edited in acme/practices", {}, ROUTE_RENDER_WAIT);
		await waitFor(
			async () => expect(screen.queryByRole("alertdialog")).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
		screen.getByRole("button", { name: "Edit in Hephaestus" });
	});

	it("asks for no recent sign-in for a move whose level closed while it ran", async () => {
		const answer = deferred();
		server.use(
			http.put(EDITED_IN_URL, async () => {
				await answer.promise;
				return stepUpRequired();
			}),
		);

		const { router, queryClient } = renderRouteAtWithRouter(PRACTICE_LEVEL);
		await screen.findByText("Edited in Hephaestus", {}, ROUTE_RENDER_WAIT);
		const dialog = await confirmMove();
		await within(dialog).findByRole("button", { name: "Moving it to the repository…" });
		// The reader leaves, as with the browser's Back, while the move runs.
		await router.navigate({
			to: "/w/$workspaceSlug/admin/practices",
			params: { workspaceSlug: "acme" },
		});
		await waitFor(
			async () => expect(screen.queryByRole("alertdialog")).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
		answer.resolve();

		// Once the answer has been handled, nothing asks the reader to sign in again.
		await waitFor(async () => expect(queryClient.isMutating()).toBe(0), ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("dialog", { name: "Confirm access" })).toBeNull();
	});

	it("keeps a move confirmed again after its level reopened apart from the earlier move's answer", async () => {
		const first = deferred();
		const second = deferred();
		let requests = 0;
		server.use(
			http.put(
				EDITED_IN_URL,
				async () => {
					requests += 1;
					await first.promise;
					return HttpResponse.json(
						{ title: "Conflict", status: 409, detail: "The earlier move was refused." },
						{ status: 409 },
					);
				},
				{ once: true },
			),
			http.put(EDITED_IN_URL, async () => {
				requests += 1;
				await second.promise;
				server.use(...practicesHandlers([inRepository]));
				return new HttpResponse(null, { status: 204 });
			}),
		);

		const { router, queryClient } = renderRouteAtWithRouter(PRACTICE_LEVEL);
		await screen.findByText("Edited in Hephaestus", {}, ROUTE_RENDER_WAIT);
		await confirmMove();
		await router.navigate({
			to: "/w/$workspaceSlug/admin/practices",
			params: { workspaceSlug: "acme" },
		});
		await waitFor(
			async () => expect(screen.queryByRole("alertdialog")).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
		await router.navigate({ href: PRACTICE_LEVEL });
		await screen.findByText("Edited in Hephaestus", {}, ROUTE_RENDER_WAIT);
		const dialog = await confirmMove();
		await waitFor(async () => expect(requests).toBe(2), ROUTE_RENDER_WAIT);

		// The earlier move's refusal arrives while the later one runs: the later dialog stays busy.
		first.resolve();
		await waitFor(async () => expect(queryClient.isMutating()).toBe(1), ROUTE_RENDER_WAIT);
		within(dialog).getByRole("button", { name: "Moving it to the repository…" });
		expect(within(dialog).queryByRole("alert")).toBeNull();

		second.resolve();
		await screen.findByText("Edited in acme/practices", {}, ROUTE_RENDER_WAIT);
	});

	it("asks for a recent sign-in after one request, then moves it on a fresh try", async () => {
		let requests = 0;
		server.use(
			http.put(
				EDITED_IN_URL,
				() => {
					requests += 1;
					return stepUpRequired();
				},
				{ once: true },
			),
			http.put(EDITED_IN_URL, () => {
				requests += 1;
				server.use(...practicesHandlers([inRepository]));
				return new HttpResponse(null, { status: 204 });
			}),
		);

		renderRouteAt(PRACTICE_LEVEL);
		await confirmMove();
		await dismissConfirmAccess();
		expect(requests).toBe(1);
		expect(screen.queryByRole("alertdialog")).toBeNull();
		screen.getByText("Edited in Hephaestus");

		const retry = await confirmMove();
		expect(within(retry).queryByRole("alert")).toBeNull();
		await screen.findByText("Edited in acme/practices", {}, ROUTE_RENDER_WAIT);
		expect(requests).toBe(2);
		expect(screen.queryByRole("alertdialog")).toBeNull();
	});

	it("offers the move unavailable, with a link to the setting, without a practice repository", async () => {
		server.use(servedRepository(null));

		renderRouteAt(PRACTICE_LEVEL);
		const move = await screen.findByRole(
			"button",
			{ name: "Move to repository" },
			ROUTE_RENDER_WAIT,
		);
		expect(move.getAttribute("aria-disabled")).toBe("true");
		fireEvent.click(move);
		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(screen.getByRole("link", { name: "practice repository" }).getAttribute("href")).toBe(
			"/w/acme/admin/practices#practice-repository",
		);
	});
});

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
	const synced = { ...practiceRepository, lastSync: report };

	it("sends Sync now, shows it running, then the report and the practice it created", async () => {
		let requests = 0;
		const answer = deferred();
		server.use(
			...practicesHandlers([]),
			servedRepository(practiceRepository),
			http.post(SYNC_URL, async () => {
				requests += 1;
				await answer.promise;
				server.use(...practicesHandlers([inRepository]), servedRepository(synced));
				return HttpResponse.json(report);
			}),
		);

		renderRouteAt("/w/acme/admin/practices");
		const card = await cardOf();
		await within(card).findByText("Not synced yet", {}, ROUTE_RENDER_WAIT);
		fireEvent.click(within(card).getByRole("button", { name: "Sync now" }));

		const syncing = await within(card).findByRole("button", { name: "Syncing…" });
		expect(syncing.getAttribute("aria-disabled")).toBe("true");
		// The card stays usable while the sync runs.
		expect(
			within(card).getByRole("button", { name: "Change" }).getAttribute("aria-disabled"),
		).toBeNull();
		await waitFor(async () => expect(requests).toBe(1), ROUTE_RENDER_WAIT);
		answer.resolve();

		await within(card).findByText(
			"1 created and 1 invalid. 1 in use without a trial.",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(card.textContent).toContain("at commit 4f2a9c1");
		within(card).getByRole("button", { name: "Sync now" });
		// The practice list reloads with the practice that the sync created.
		await screen.findByRole("link", { name: "Explain the change" }, ROUTE_RENDER_WAIT);
		await screen.findByText("Practice repository sync finished", {}, ROUTE_RENDER_WAIT);
		expect(requests).toBe(1);
	});

	it("keeps the server's reason for a refused sync on the card", async () => {
		server.use(
			servedRepository(synced),
			http.post(SYNC_URL, () =>
				HttpResponse.json(
					{
						title: "Conflict",
						status: 409,
						detail: "Another sync finished while the folders were read. Sync again.",
					} satisfies ProblemDetail,
					{ status: 409 },
				),
			),
		);

		renderRouteAt("/w/acme/admin/practices");
		const card = await cardOf();
		fireEvent.click(
			await within(card).findByRole("button", { name: "Sync now" }, ROUTE_RENDER_WAIT),
		);

		const refusal = await within(card).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(refusal.textContent).toContain("We could not sync the practice repository");
		expect(refusal.textContent).toContain(
			"Another sync finished while the folders were read. Sync again.",
		);
		within(card).getByRole("button", { name: "Sync now" });
		// The last report stays: the refused sync changed nothing.
		within(card).getByText("1 created and 1 invalid. 1 in use without a trial.");
	});

	it("links a practice of the report to its level, and leaves a folder with no practice plain", async () => {
		server.use(...practicesHandlers([inRepository]), servedRepository(synced));

		renderRouteAt("/w/acme/admin/practices");
		const card = await cardOf();
		fireEvent.click(
			await within(card).findByRole("button", { name: "Report by folder" }, ROUTE_RENDER_WAIT),
		);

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

	it("does not call a sync refused when the server gave no usable answer", async () => {
		server.use(
			servedRepository(synced),
			http.post(SYNC_URL, () =>
				HttpResponse.json({ title: "Bad Gateway", status: 502 } satisfies ProblemDetail, {
					status: 502,
				}),
			),
		);

		renderRouteAt("/w/acme/admin/practices");
		const card = await cardOf();
		fireEvent.click(
			await within(card).findByRole("button", { name: "Sync now" }, ROUTE_RENDER_WAIT),
		);

		const failure = await within(card).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(failure.textContent).toContain("We do not know if the sync ran");
		within(card).getByRole("button", { name: "Sync now" });
	});

	it("says why a sync was refused after the reader left Practice setup", async () => {
		const answer = deferred();
		server.use(
			servedRepository(practiceRepository),
			http.post(SYNC_URL, async () => {
				await answer.promise;
				return HttpResponse.json(
					{
						title: "Conflict",
						status: 409,
						detail: "The practice repository cannot be fetched now. Try again later.",
					} satisfies ProblemDetail,
					{ status: 409 },
				);
			}),
		);

		const { router } = renderRouteAtWithRouter("/w/acme/admin/practices");
		const card = await cardOf();
		fireEvent.click(
			await within(card).findByRole("button", { name: "Sync now" }, ROUTE_RENDER_WAIT),
		);
		await within(card).findByRole("button", { name: "Syncing…" });
		await router.navigate({
			to: "/w/$workspaceSlug/admin/practices/releases",
			params: { workspaceSlug: "acme" },
		});
		await waitFor(
			async () => expect(screen.queryByRole("region", { name: "Practice repository" })).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
		answer.resolve();

		await screen.findByText("We could not sync the practice repository", {}, ROUTE_RENDER_WAIT);
		screen.getByText("The practice repository cannot be fetched now. Try again later.");
	});

	it("says that it does not know if a sync ran, beside a report that this page had not read yet", async () => {
		// Automation synced after this page read the setting: its report says nothing of this sync.
		let served: Wire<PracticeRepository> = practiceRepository;
		server.use(
			http.get(SETTING_URL, () => HttpResponse.json(served)),
			http.post(SYNC_URL, () =>
				HttpResponse.json({ title: "Server error", status: 500 } satisfies ProblemDetail, {
					status: 500,
				}),
			),
		);

		renderRouteAt("/w/acme/admin/practices");
		const card = await cardOf();
		await within(card).findByText("Not synced yet", {}, ROUTE_RENDER_WAIT);
		served = synced;
		fireEvent.click(within(card).getByRole("button", { name: "Sync now" }));

		const failure = await within(card).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(failure.textContent).toContain("We do not know if the sync ran");
		within(card).getByText("1 created and 1 invalid. 1 in use without a trial.");
	});

	it("says why a sync was refused after another admin unset the repository", async () => {
		server.use(
			servedRepository(practiceRepository),
			http.post(SYNC_URL, () =>
				HttpResponse.json(
					{
						title: "Conflict",
						status: 409,
						detail: "This workspace has no practice repository.",
					} satisfies ProblemDetail,
					{ status: 409 },
				),
			),
		);

		renderRouteAt("/w/acme/admin/practices");
		const card = await cardOf();
		const syncNow = await within(card).findByRole(
			"button",
			{ name: "Sync now" },
			ROUTE_RENDER_WAIT,
		);
		server.use(servedRepository(null));
		syncNow.focus();
		fireEvent.click(syncNow);

		await screen.findByText("This workspace has no practice repository.", {}, ROUTE_RENDER_WAIT);
		screen.getByText("We could not sync the practice repository");
		// Sync now left with the setting, so focus goes to the action that is left.
		const setAgain = within(card).getByRole("button", { name: "Set practice repository" });
		await waitFor(() => expect(document.activeElement).toBe(setAgain));
	});

	it("takes a refusal off the card when another admin changes the repository", async () => {
		let served: Wire<PracticeRepository> = practiceRepository;
		server.use(
			http.get(SETTING_URL, () => HttpResponse.json(served)),
			http.post(SYNC_URL, () =>
				HttpResponse.json(
					{
						title: "Conflict",
						status: 409,
						detail: "The practice repository cannot be fetched now. Try again later.",
					} satisfies ProblemDetail,
					{ status: 409 },
				),
			),
		);

		const { queryClient } = renderRouteAtWithRouter("/w/acme/admin/practices");
		const card = await cardOf();
		fireEvent.click(
			await within(card).findByRole("button", { name: "Sync now" }, ROUTE_RENDER_WAIT),
		);
		await within(card).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		served = { ...practiceRepository, repositoryItemId: "8", nameWithOwner: "acme/handbook" };
		// As a return to the window does.
		await act(async () => queryClient.invalidateQueries());

		await within(card).findByText("acme/handbook", {}, ROUTE_RENDER_WAIT);
		expect(within(card).queryByRole("alert")).toBeNull();
	});

	it("clears a refused sync when the setting changes", async () => {
		const handbook = {
			...practiceRepository,
			repositoryItemId: "8",
			nameWithOwner: "acme/handbook",
		};
		server.use(
			monitoredRepositories(),
			servedRepository(practiceRepository),
			http.post(SYNC_URL, () =>
				HttpResponse.json(
					{
						title: "Conflict",
						status: 409,
						detail: "The practice repository changed while its folders were read. Try again.",
					} satisfies ProblemDetail,
					{ status: 409 },
				),
			),
			http.put(SETTING_URL, () => {
				server.use(servedRepository(handbook));
				return HttpResponse.json(handbook);
			}),
		);

		renderRouteAt("/w/acme/admin/practices");
		const card = await cardOf();
		fireEvent.click(
			await within(card).findByRole("button", { name: "Sync now" }, ROUTE_RENDER_WAIT),
		);
		await within(card).findByRole("alert", {}, ROUTE_RENDER_WAIT);

		fireEvent.click(within(card).getByRole("button", { name: "Change" }));
		const dialog = await screen.findByRole("dialog", { name: "Change practice repository" });
		await chooseRepository(dialog, "acme/handbook");
		fireEvent.click(within(dialog).getByRole("button", { name: "Change practice repository" }));

		await within(card).findByText("acme/handbook", {}, ROUTE_RENDER_WAIT);
		expect(within(card).queryByRole("alert")).toBeNull();
	});

	it("keeps the report of a sync sent under the old setting off a setting saved meanwhile", async () => {
		const handbook = {
			...practiceRepository,
			repositoryItemId: "8",
			nameWithOwner: "acme/handbook",
		};
		const answer = deferred();
		server.use(
			monitoredRepositories(),
			servedRepository(practiceRepository),
			http.post(SYNC_URL, async () => {
				await answer.promise;
				// The read after the answer fails, so only the answer could put its report on the card.
				server.use(
					http.get(SETTING_URL, () =>
						HttpResponse.json({ title: "Bad Gateway", status: 502 } satisfies ProblemDetail, {
							status: 502,
						}),
					),
				);
				return HttpResponse.json(report);
			}),
			http.put(SETTING_URL, () => {
				server.use(servedRepository(handbook));
				return HttpResponse.json(handbook);
			}),
		);

		const { queryClient } = renderRouteAtWithRouter("/w/acme/admin/practices");
		const card = await cardOf();
		fireEvent.click(
			await within(card).findByRole("button", { name: "Sync now" }, ROUTE_RENDER_WAIT),
		);
		await within(card).findByRole("button", { name: "Syncing…" });

		fireEvent.click(within(card).getByRole("button", { name: "Change" }));
		const dialog = await screen.findByRole("dialog", { name: "Change practice repository" });
		await chooseRepository(dialog, "acme/handbook");
		fireEvent.click(within(dialog).getByRole("button", { name: "Change practice repository" }));

		await within(card).findByText("acme/handbook", {}, ROUTE_RENDER_WAIT);
		// The sync under the old setting no longer runs on this card.
		await within(card).findByRole("button", { name: "Sync now" }, ROUTE_RENDER_WAIT);
		answer.resolve();

		await waitFor(async () => expect(queryClient.isMutating()).toBe(0), ROUTE_RENDER_WAIT);
		within(card).getByText("Not synced yet");
		expect(card.textContent).not.toContain("at commit 4f2a9c1");
		within(card).getByRole("button", { name: "Sync now" });
	});

	it("reloads the guide and the catalog updates that a sync can change", async () => {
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
		let releaseReads = 0;
		// Before the practice handlers, whose slug handler would answer these paths.
		server.use(
			http.get("*/workspaces/:workspaceSlug/practices/releases", () => {
				releaseReads += 1;
				return HttpResponse.json([]);
			}),
			http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/guidance", () =>
				HttpResponse.json(wireGuidance("explain-the-change", "Synced guide")),
			),
			...practicesHandlers([inRepository]),
			servedRepository(practiceRepository),
			http.post(SYNC_URL, () => {
				server.use(servedRepository(synced));
				return HttpResponse.json(report);
			}),
		);

		renderRouteAt("/w/acme/admin/practices", queryClient);
		const card = await cardOf();
		await waitFor(async () => expect(releaseReads).toBe(1), ROUTE_RENDER_WAIT);
		fireEvent.click(
			await within(card).findByRole("button", { name: "Sync now" }, ROUTE_RENDER_WAIT),
		);

		await waitFor(async () => expect(releaseReads).toBe(2), ROUTE_RENDER_WAIT);
		await waitFor(async () => expect(queryClient.isMutating()).toBe(0), ROUTE_RENDER_WAIT);
		await expect(queryClient.query(guidance)).resolves.toMatchObject({
			guide: { markdown: "Synced guide" },
		});
	});

	it("says in a message, not on the card, why a sync under a setting replaced meanwhile was refused", async () => {
		const handbook = {
			...practiceRepository,
			repositoryItemId: "8",
			nameWithOwner: "acme/handbook",
		};
		const answer = deferred();
		server.use(
			monitoredRepositories(),
			servedRepository(practiceRepository),
			http.post(SYNC_URL, async () => {
				await answer.promise;
				return HttpResponse.json(
					{
						title: "Conflict",
						status: 409,
						detail: "The practice repository changed while its folders were read. Try again.",
					} satisfies ProblemDetail,
					{ status: 409 },
				);
			}),
			http.put(SETTING_URL, () => {
				server.use(servedRepository(handbook));
				return HttpResponse.json(handbook);
			}),
		);

		const { queryClient } = renderRouteAtWithRouter("/w/acme/admin/practices");
		const card = await cardOf();
		fireEvent.click(
			await within(card).findByRole("button", { name: "Sync now" }, ROUTE_RENDER_WAIT),
		);
		await within(card).findByRole("button", { name: "Syncing…" });
		fireEvent.click(within(card).getByRole("button", { name: "Change" }));
		const dialog = await screen.findByRole("dialog", { name: "Change practice repository" });
		await chooseRepository(dialog, "acme/handbook");
		fireEvent.click(within(dialog).getByRole("button", { name: "Change practice repository" }));
		await within(card).findByText("acme/handbook", {}, ROUTE_RENDER_WAIT);
		answer.resolve();

		await waitFor(async () => expect(queryClient.isMutating()).toBe(0), ROUTE_RENDER_WAIT);
		await screen.findByText("We could not sync the practice repository", {}, ROUTE_RENDER_WAIT);
		expect(within(card).queryByRole("alert")).toBeNull();
		within(card).getByRole("button", { name: "Sync now" });
	});

	it("keeps a sync started under the new setting running when the old one answers", async () => {
		const handbook = {
			...practiceRepository,
			repositoryItemId: "8",
			nameWithOwner: "acme/handbook",
		};
		const first = deferred();
		const second = deferred();
		server.use(
			monitoredRepositories(),
			servedRepository(practiceRepository),
			http.post(
				SYNC_URL,
				async () => {
					await first.promise;
					return HttpResponse.json(report);
				},
				{ once: true },
			),
			http.post(SYNC_URL, async () => {
				await second.promise;
				server.use(servedRepository({ ...handbook, lastSync: report }));
				return HttpResponse.json(report);
			}),
			http.put(SETTING_URL, () => {
				server.use(servedRepository(handbook));
				return HttpResponse.json(handbook);
			}),
		);

		const { queryClient } = renderRouteAtWithRouter("/w/acme/admin/practices");
		const card = await cardOf();
		fireEvent.click(
			await within(card).findByRole("button", { name: "Sync now" }, ROUTE_RENDER_WAIT),
		);
		await within(card).findByRole("button", { name: "Syncing…" });
		fireEvent.click(within(card).getByRole("button", { name: "Change" }));
		const dialog = await screen.findByRole("dialog", { name: "Change practice repository" });
		await chooseRepository(dialog, "acme/handbook");
		fireEvent.click(within(dialog).getByRole("button", { name: "Change practice repository" }));
		await within(card).findByText("acme/handbook", {}, ROUTE_RENDER_WAIT);
		fireEvent.click(
			await within(card).findByRole("button", { name: "Sync now" }, ROUTE_RENDER_WAIT),
		);
		await waitFor(async () => expect(queryClient.isMutating()).toBe(2), ROUTE_RENDER_WAIT);

		// The sync under the old setting answers: the one under the new setting still runs.
		first.resolve();
		await waitFor(async () => expect(queryClient.isMutating()).toBe(1), ROUTE_RENDER_WAIT);
		within(card).getByRole("button", { name: "Syncing…" });

		second.resolve();
		await within(card).findByText(
			"1 created and 1 invalid. 1 in use without a trial.",
			{},
			ROUTE_RENDER_WAIT,
		);
		within(card).getByRole("button", { name: "Sync now" });
	});
});
