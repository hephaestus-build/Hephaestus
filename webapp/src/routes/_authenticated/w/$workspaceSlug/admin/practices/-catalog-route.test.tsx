import { QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, renderHook, act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { assert, beforeAll, beforeEach, describe, expect, it, onTestFinished, vi } from "vitest";
import { usePracticeFeedbackModeMutations } from "@/areas/practices/hooks/use-practice-feedback-mode-mutations";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";

import type { CatalogGroupAdoptionPreview } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { saveBlobFile } from "@/lib/download";
import { definitionOf } from "@/mocks/fixtures/practice";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAtWithRouter,
	renderRouteAt,
} from "@/test/router-harness";

import {
	practiceSetupHandlers,
	practicesHandlers,
	wireGroup,
	wirePractice,
} from "./-practice-server";

vi.mock("@/lib/download", () => ({ saveBlobFile: vi.fn() }));

beforeAll(async () => loadRouteCode("/w/acme/admin/practices"), ROUTE_RENDER_WAIT.timeout);

beforeEach(() => {
	server.use(...practiceSetupHandlers());
});

async function confirmDeletion(name: string, subject: "practice" | "group") {
	const action = `Delete ${subject}`;
	await chooseAction(name, action);
	const dialog = await screen.findByRole("alertdialog", { name: `${action} “${name}”?` });
	fireEvent.click(within(dialog).getByRole("button", { name: action }));
}

const serverError = () =>
	HttpResponse.json({ status: 500, title: "Internal Server Error" }, { status: 500 });

async function chooseAction(name: string, action: string) {
	fireEvent.click(
		await screen.findByRole("button", { name: `More actions for ${name}` }, ROUTE_RENDER_WAIT),
	);
	fireEvent.click(await screen.findByRole("menuitem", { name: action }));
}

/** Types a name into the group dialog and presses its action. */
async function nameGroup(action: string, name: string) {
	const dialog = within(await screen.findByRole("dialog"));
	fireEvent.change(dialog.getByRole("textbox", { name: "Name" }), { target: { value: name } });
	fireEvent.click(dialog.getByRole("button", { name: action }));
}

async function groupedPractice() {
	const delivery = wireGroup("delivery", "Delivery", { etag: '"first"' });
	const practice = wirePractice({
		slug: "small-changes",
		groupSlug: "delivery",
		definition: definitionOf({ name: "Small changes" }),
	});
	const tags: (string | null)[] = [];
	server.use(
		...practicesHandlers([practice]),
		http.get("*/workspaces/acme/practice-groups", () => HttpResponse.json([delivery])),
		http.patch("*/workspaces/acme/practices/small-changes/group", () => {
			delivery.etag = '"moved"';
			practice.groupSlug = null;
			return HttpResponse.json([practice]);
		}),
		http.patch("*/workspaces/acme/practices/small-changes/feedback-mode", () => {
			delivery.etag = '"mode"';
			return HttpResponse.json(practice);
		}),
		http.delete("*/workspaces/acme/practice-groups/delivery", ({ request }) => {
			tags.push(request.headers.get("If-Match"));
			return new HttpResponse(null, { status: 204 });
		}),
	);
	const client = renderRouteAt("/w/acme/admin/practices");
	const actions = await screen.findByRole(
		"button",
		{ name: "More actions for Small changes" },
		ROUTE_RENDER_WAIT,
	);
	return { client, actions, delivery, practice, tags };
}

describe("deleting from the practice catalog", () => {
	it("uses the new group tag after moving a practice", async () => {
		const { client, actions, delivery, tags } = await groupedPractice();
		fireEvent.click(actions);
		fireEvent.click(await screen.findByRole("menuitemradio", { name: "Unassigned" }));
		await waitFor(() => {
			expect(delivery.etag).toBe('"moved"');
			expect(client.isMutating()).toBe(0);
		});
		await confirmDeletion("Delivery", "group");
		await waitFor(() => expect(tags).toStrictEqual(['"moved"']));
	});

	it("uses the new group tag after changing a practice feedback mode", async () => {
		const { client, practice, tags } = await groupedPractice();
		const { result } = renderHook(() => usePracticeFeedbackModeMutations("acme"), {
			wrapper: ({ children }) => (
				<QueryClientProvider client={client}>{children}</QueryClientProvider>
			),
		});
		await act(async () => {
			await result.current.setPracticeFeedbackMode.mutateAsync({
				path: { workspaceSlug: "acme", practiceSlug: practice.slug },
				body: { feedbackMode: "OFF", workCopyEnabled: null },
			});
		});
		await confirmDeletion("Delivery", "group");
		await waitFor(() => expect(tags).toStrictEqual(['"mode"']));
	});

	it.each([
		{ subject: "practice", name: "Small changes", endpoint: "practices/small-changes" },
		{ subject: "group", name: "Delivery", endpoint: "practice-groups/delivery" },
	] as const)(
		"waits for confirmation after the $subject changed",
		async ({ subject, name, endpoint }) => {
			const group = wireGroup("delivery", "Delivery", { etag: '"first"' });
			const practice = {
				...wirePractice({
					slug: "small-changes",
					definition: definitionOf({ name: "Small changes" }),
				}),
				etag: '"first"',
			};
			const tags: (string | null)[] = [];
			const response = vi
				.fn<() => Response>()
				.mockReturnValueOnce(HttpResponse.json({ status: 412 }, { status: 412 }))
				.mockReturnValue(new HttpResponse(null, { status: 204 }));
			server.use(
				...practicesHandlers([practice]),
				http.get("*/workspaces/acme/practice-groups", () => HttpResponse.json([group])),
				http.delete(`*/workspaces/acme/${endpoint}`, ({ request }) => {
					tags.push(request.headers.get("If-Match"));
					group.etag = '"second"';
					practice.etag = '"second"';
					return response();
				}),
			);
			renderRouteAt("/w/acme/admin/practices");
			await confirmDeletion(name, subject);
			const dialog = await screen.findByRole("alertdialog", { name: `This ${subject} changed` });
			fireEvent.click(within(dialog).getByRole("button", { name: "Close" }));
			await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
			expect(tags).toStrictEqual(['"first"']);
			await confirmDeletion(name, subject);
			await waitFor(() => expect(tags).toStrictEqual(['"first"', '"second"']));
		},
	);
});

/** A practice and a group; each change the reader asks for fails. */
function refuseEachChange() {
	const writes = vi.fn<(method: string) => void>();
	const write = ({ request }: { request: Request }) => {
		writes(request.method);
		return serverError();
	};
	server.use(
		...practicesHandlers([
			wirePractice({
				slug: "small-changes",
				definition: definitionOf({ name: "Small changes" }),
			}),
		]),
		http.get("*/workspaces/acme/practice-groups", () =>
			HttpResponse.json([wireGroup("delivery", "Delivery")]),
		),
		http.patch("*/workspaces/acme/*", write),
		http.delete("*/workspaces/acme/*", write),
	);
	return writes;
}

describe("dialogs that ask before a change", () => {
	it.each([
		{ name: "Delivery", action: "Delete group" },
		{ name: "Small changes", action: "Delete practice" },
		{ name: "Small changes", action: "Stop practice" },
	])("$action changes nothing when the reader cancels", async ({ name, action }) => {
		const writes = refuseEachChange();
		renderRouteAt("/w/acme/admin/practices");
		await chooseAction(name, action);

		const dialog = await screen.findByRole("alertdialog");
		fireEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));

		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		screen.getByRole("button", { name: `More actions for ${name}` });
		expect(writes).not.toHaveBeenCalled();
	});

	it.each([
		{ subject: "group", name: "Delivery" },
		{ subject: "practice", name: "Small changes" },
	] as const)("keeps the question open when the $subject cannot be deleted", async (row) => {
		const writes = refuseEachChange();
		renderRouteAt("/w/acme/admin/practices");
		await confirmDeletion(row.name, row.subject);

		await screen.findByText(`We could not delete the ${row.subject}. Try again.`);
		expect(writes).toHaveBeenCalledExactlyOnceWith("DELETE");
		const dialog = screen.getByRole("alertdialog", {
			name: `Delete ${row.subject} “${row.name}”?`,
		});
		await within(dialog).findByRole("button", { name: `Delete ${row.subject}` });
	});
});

describe("practice catalog route", () => {
	it("keeps the catalog available while new reviews are paused", async () => {
		renderRouteAt("/w/acme/admin/practices");

		await screen.findByRole("heading", { name: "Practice setup" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Enable practices" })).toBeNull();
	});

	it("restores the kind of work filter from the URL, and changes and clears it there", async () => {
		server.use(
			...practicesHandlers([
				wirePractice({
					slug: "small-changes",
					definition: definitionOf({ name: "Small changes" }),
				}),
				wirePractice({
					slug: "clear-issue",
					kind: "scm.issue",
					definition: definitionOf({ name: "Clear issue" }),
				}),
			]),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/admin/practices?focus=scm.issue");

		await screen.findByText("Clear the filter to reorder practices.", {}, ROUTE_RENDER_WAIT);
		await screen.findByRole("link", { name: "Clear issue" });
		expect(screen.queryByRole("link", { name: "Small changes" })).toBeNull();

		const kinds = within(screen.getByRole("radiogroup", { name: "Filter by kind of work" }));
		fireEvent.click(kinds.getByRole("radio", { name: /^Code changes/u }));
		await screen.findByRole("link", { name: "Small changes" });
		expect(screen.queryByRole("link", { name: "Clear issue" })).toBeNull();
		expect(router.state.location.search.focus).toBe("scm.pull_request");

		fireEvent.click(kinds.getByRole("radio", { name: /^All/u }));
		await screen.findByRole("link", { name: "Clear issue" });
		expect(router.state.location.search.focus).toBeUndefined();
	});

	it("opens and closes the instance catalog in the address", async () => {
		server.use(
			http.get("*/workspaces/acme/practice-catalog/adoption", () => HttpResponse.json([])),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/admin/practices");
		const toggle = await screen.findByRole(
			"button",
			{ name: "Show catalog", pressed: false },
			ROUTE_RENDER_WAIT,
		);

		fireEvent.click(toggle);
		await screen.findByRole("heading", { name: "Instance catalog" });
		expect(router.state.location.search.library).toBe(true);

		fireEvent.click(toggle);
		await waitFor(() =>
			expect(screen.queryByRole("heading", { name: "Instance catalog" })).toBeNull(),
		);
		expect(router.state.location.search.library).toBeUndefined();
	});

	it("offers Retry when the practices cannot be read", async () => {
		server.use(
			http.get("*/workspaces/acme/practices", serverError, { once: true }),
			...practicesHandlers([
				wirePractice({
					slug: "small-changes",
					definition: definitionOf({ name: "Small changes" }),
				}),
			]),
		);
		renderRouteAt("/w/acme/admin/practices");

		await screen.findByText("We could not load practices", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Create group" })).toBeNull();
		fireEvent.click(screen.getByRole("button", { name: "Retry" }));

		await screen.findByRole("link", { name: "Small changes" });
		expect(screen.queryByText("We could not load practices")).toBeNull();
	});

	it("creates a group and shows it", async () => {
		const sent = vi.fn<(body: unknown) => void>();
		const groups: ReturnType<typeof wireGroup>[] = [];
		server.use(
			http.get("*/workspaces/acme/practice-groups", () => HttpResponse.json(groups)),
			http.post("*/workspaces/acme/practice-groups", async ({ request }) => {
				sent(await request.json());
				const created = wireGroup("clear-delivery", "Clear delivery");
				groups.push(created);
				return HttpResponse.json(created, { status: 201 });
			}),
		);
		renderRouteAt("/w/acme/admin/practices");
		fireEvent.click(await screen.findByRole("button", { name: "Create group" }, ROUTE_RENDER_WAIT));
		await nameGroup("Create group", "Clear delivery");

		await screen.findByRole("button", { name: "More actions for Clear delivery" });
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		expect(sent).toHaveBeenCalledExactlyOnceWith(
			expect.objectContaining({ slug: "clear-delivery", name: "Clear delivery", icon: null }),
		);
	});

	it.each([
		{
			change: "was hidden",
			next: [wireGroup("delivery", "Delivery", { shownToPeople: false })],
			shownToPeople: false,
		},
		{ change: "was deleted", next: [], shownToPeople: true },
	])(
		"keeps the new name when the group $change meanwhile and the server refuses it",
		async ({ next, shownToPeople }) => {
			const sent = vi.fn<(body: unknown) => void>();
			let groups = [wireGroup("delivery", "Delivery", { shownToPeople: true })];
			server.use(
				http.get("*/workspaces/acme/practice-groups", () => HttpResponse.json(groups)),
				http.patch("*/workspaces/acme/practice-groups/delivery", async ({ request }) => {
					sent(await request.json());
					return HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });
				}),
			);
			const client = renderRouteAt("/w/acme/admin/practices");
			await chooseAction("Delivery", "Rename");
			await screen.findByRole("dialog", { name: "Edit group" });
			groups = next;
			await act(async () => client.invalidateQueries());

			await nameGroup("Save group", "Clear delivery");

			await screen.findByText("We could not update the group. Try again.");
			screen.getByDisplayValue("Clear delivery");
			expect(sent).toHaveBeenCalledExactlyOnceWith(
				expect.objectContaining({ name: "Clear delivery", shownToPeople }),
			);
		},
	);

	it("stops a practice after the confirmation, keeps a refusal in the dialog, and resumes it", async () => {
		const practice = wirePractice({
			slug: "small-changes",
			definition: definitionOf({ name: "Small changes" }),
		});
		const saved = { ...practice };
		const save = (state: typeof saved.state) => () => {
			saved.state = state;
			return HttpResponse.json(saved);
		};
		const sent = vi.fn<(body: unknown) => void>();
		const refusal = "Another request is changing this data. Reload and try again.";
		const answer = vi
			.fn<() => Response>()
			.mockReturnValueOnce(HttpResponse.json({ status: 409, detail: refusal }, { status: 409 }))
			.mockImplementationOnce(save("STOPPED"))
			.mockImplementationOnce(save("ACTIVE"));
		server.use(
			...practicesHandlers([saved]),
			http.patch("*/workspaces/acme/practices/small-changes/state", async ({ request }) => {
				sent(await request.json());
				return answer();
			}),
		);
		renderRouteAt("/w/acme/admin/practices");
		const user = userEvent.setup();
		const openMenu = async () =>
			user.click(
				await screen.findByRole(
					"button",
					{ name: "More actions for Small changes" },
					ROUTE_RENDER_WAIT,
				),
			);

		await openMenu();
		await user.click(await screen.findByRole("menuitem", { name: "Stop practice" }));
		const dialog = await screen.findByRole("alertdialog", {
			name: "Stop practice “Small changes”?",
		});
		expect(sent).not.toHaveBeenCalled();
		await user.click(within(dialog).getByRole("button", { name: "Stop practice" }));
		await within(dialog).findByText(refusal);
		expect(screen.queryByText("Stopped")).toBeNull();

		await user.click(within(dialog).getByRole("button", { name: "Stop practice" }));
		await screen.findByText("Stopped");
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());

		await openMenu();
		await user.click(await screen.findByRole("menuitem", { name: "Resume practice" }));
		await waitFor(() => expect(screen.queryByText("Stopped")).toBeNull());
		expect(sent.mock.calls).toStrictEqual([
			[{ state: "STOPPED" }],
			[{ state: "STOPPED" }],
			[{ state: "ACTIVE" }],
		]);
	});

	it("returns a keyboard-moved practice to its saved group when the move fails", async () => {
		const delivery = wireGroup("delivery", "Delivery");
		const quality = wireGroup("quality", "Quality", { position: 1 });
		const practice = wirePractice({
			slug: "small-changes",
			groupSlug: "delivery",
			definition: definitionOf({ name: "Small changes" }),
		});
		const reply = deferred();
		const sent = vi.fn<(body: unknown) => void>();
		server.use(
			http.get("*/workspaces/:workspaceSlug/practice-groups", () =>
				HttpResponse.json([delivery, quality]),
			),
			...practicesHandlers([practice]),
			http.patch("*/workspaces/acme/practices/small-changes/group", async ({ request }) => {
				sent(await request.json());
				await reply.promise;
				return HttpResponse.json({ status: 409, title: "Order changed" }, { status: 409 });
			}),
		);

		renderRouteAt("/w/acme/admin/practices");
		const handleName = { name: "Reorder Small changes" };
		const handle = await screen.findByRole("button", handleName, ROUTE_RENDER_WAIT);
		const deliveryPanel = handle.closest("[data-slot=accordion-panel]");
		const qualityTrigger = screen.getByRole("button", { name: /^Quality/u });
		const qualityPanelId = qualityTrigger.getAttribute("aria-controls");
		assert(qualityPanelId !== null);
		const qualityPanel = document.getElementById(qualityPanelId);
		assert(deliveryPanel instanceof HTMLElement);
		assert(qualityPanel instanceof HTMLElement);
		const inDelivery = within(deliveryPanel);
		const inQuality = within(qualityPanel);

		const user = userEvent.setup();
		handle.focus();
		await user.keyboard("[Space][ArrowRight]");
		const movedHandle = await inQuality.findByRole("button", handleName);
		await waitFor(() => expect(document.activeElement).toBe(movedHandle));
		expect(sent).not.toHaveBeenCalled();

		try {
			await user.keyboard("[Space]");
			await waitFor(() =>
				expect(sent).toHaveBeenCalledExactlyOnceWith({ groupSlug: "quality", position: 0 }),
			);
			const savingHandle = inQuality.getByRole("button", handleName);
			expect(inDelivery.queryByRole("button", handleName)).toBeNull();
			expect(savingHandle.getAttribute("aria-disabled")).toBe("true");
			expect(document.activeElement).toBe(savingHandle);
		} finally {
			reply.resolve();
		}

		await screen.findByText("We could not move the practice. Try again.", {}, ROUTE_RENDER_WAIT);
		const restoredHandle = inDelivery.getByRole("button", handleName);
		expect(inQuality.queryByRole("button", handleName)).toBeNull();
		expect(restoredHandle.closest("[data-moving]")).toBeNull();

		await waitFor(() => expect(restoredHandle.getAttribute("aria-disabled")).not.toBe("true"));
		expect(document.activeElement).toBe(restoredHandle);
		await user.keyboard("[Space][ArrowRight]");
		const retryHandle = await inQuality.findByRole("button", handleName);
		await waitFor(() => expect(document.activeElement).toBe(retryHandle));
		await user.keyboard("[Escape]");
		expect(inQuality.queryByRole("button", handleName)).toBeNull();
		expect(sent).toHaveBeenCalledOnce();
	});

	it("returns focus to a practice's actions when its menu move fails", async () => {
		const delivery = wireGroup("delivery", "Delivery");
		const quality = wireGroup("quality", "Quality", { position: 1 });
		const practice = wirePractice({
			slug: "small-changes",
			groupSlug: "delivery",
			definition: definitionOf({ name: "Small changes" }),
		});
		const reply = deferred();
		const sent = vi.fn<(body: unknown) => void>();
		server.use(
			http.get("*/workspaces/:workspaceSlug/practice-groups", () =>
				HttpResponse.json([delivery, quality]),
			),
			...practicesHandlers([practice]),
			http.patch("*/workspaces/acme/practices/small-changes/group", async ({ request }) => {
				sent(await request.json());
				await reply.promise;
				return HttpResponse.json({ status: 409, title: "Order changed" }, { status: 409 });
			}),
		);

		renderRouteAt("/w/acme/admin/practices");
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole(
				"button",
				{ name: "More actions for Small changes" },
				ROUTE_RENDER_WAIT,
			),
		);
		await user.click(await screen.findByRole("menuitemradio", { name: "Quality" }));
		await waitFor(() =>
			expect(sent).toHaveBeenCalledExactlyOnceWith({ groupSlug: "quality", position: 0 }),
		);
		const movedActions = await screen.findByRole("button", {
			name: "More actions for Small changes",
		});
		await waitFor(() => expect(document.activeElement).toBe(movedActions));
		reply.resolve();

		await screen.findByText("We could not move the practice. Try again.", {}, ROUTE_RENDER_WAIT);
		const deliveryPanelId = screen
			.getByRole("button", { name: /^Delivery/u })
			.getAttribute("aria-controls");
		assert(deliveryPanelId !== null);
		const deliveryPanel = document.getElementById(deliveryPanelId);
		assert(deliveryPanel instanceof HTMLElement);
		const restoredActions = within(deliveryPanel).getByRole("button", {
			name: "More actions for Small changes",
		});
		await waitFor(() => expect(document.activeElement).toBe(restoredActions));
	});

	it("keeps a group visible on practice profiles while a change is pending and if it fails", async () => {
		const group = wireGroup("review-ready-work", "Review-ready work", { shownToPeople: true });
		const response = deferred();
		const save = vi.fn();
		server.use(
			http.get("*/workspaces/:workspaceSlug/practice-groups", () => HttpResponse.json([group])),
			http.patch("*/workspaces/:workspaceSlug/practice-groups/:groupSlug", async ({ request }) => {
				save(await request.json());
				await response.promise;
				return HttpResponse.json({ status: 500 }, { status: 500 });
			}),
		);
		renderRouteAt("/w/acme/admin/practices");
		const toggle = await screen.findByRole(
			"switch",
			{ name: "Show Review-ready work on Practices pages" },
			ROUTE_RENDER_WAIT,
		);
		try {
			fireEvent.click(toggle);
			await waitFor(() =>
				expect(save).toHaveBeenCalledWith(expect.objectContaining({ shownToPeople: false })),
			);
			expect(toggle.getAttribute("aria-checked")).toBe("true");
		} finally {
			response.resolve();
		}
		await screen.findByText("We could not update the group. Try again.");
		expect(toggle.getAttribute("aria-checked")).toBe("true");
	});
});

describe.each([
	{ palette: "Color", option: "Amber", change: { color: "amber" } },
	{ palette: "Icon", option: "Git branch", change: { icon: "GitBranch" } },
])("group $palette picker", ({ palette, option, change }) => {
	it.each([
		{ status: 200, accepted: true, update: change },
		{ status: 500, accepted: false, update: {} },
	])(
		"keeps the saved appearance while the request runs ($status)",
		async ({ status, accepted, update }) => {
			vi.useFakeTimers({ shouldAdvanceTime: true });
			onTestFinished(() => {
				vi.useRealTimers();
			});
			const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
			let group = wireGroup("review-ready-work", "Review-ready work", {
				color: "sky",
				icon: "Package",
			});
			const response = deferred();
			const writes: unknown[] = [];
			server.use(
				http.get("*/workspaces/:workspaceSlug/practice-groups", () => HttpResponse.json([group])),
				http.patch(
					"*/workspaces/:workspaceSlug/practice-groups/:groupSlug",
					async ({ request }) => {
						writes.push(await request.json());
						await response.promise;
						group = { ...group, ...update };
						return HttpResponse.json(group, { status });
					},
				),
			);
			renderRouteAt("/w/acme/admin/practices");
			const trigger = await screen.findByRole(
				"button",
				{ name: "Edit the icon and color for Review-ready work" },
				ROUTE_RENDER_WAIT,
			);
			const savedVisual = trigger.innerHTML;
			try {
				await user.click(trigger);
				const choices = within(await screen.findByRole("group", { name: palette }));
				await user.click(choices.getByRole("button", { name: option }));
				await waitFor(() => expect(writes).toStrictEqual([expect.objectContaining(change)]));
				await vi.advanceTimersByTimeAsync(1000);
				expect(trigger.innerHTML).toBe(savedVisual);
				expect(trigger.hasAttribute("disabled")).toBe(true);
				await user.click(trigger);
			} finally {
				response.resolve();
			}
			await waitFor(() => expect(trigger.hasAttribute("disabled")).toBe(false));
			await waitFor(() =>
				expect(screen.queryAllByText("We could not update the group. Try again.")).toHaveLength(
					Number(!accepted),
				),
			);
			expect(trigger.innerHTML !== savedVisual).toBe(accepted);
			expect(writes).toHaveLength(1);
		},
	);
});

describe("resetting a group to the catalog", () => {
	const edited = wireGroup("review-ready-work", "Review-ready work", {
		description: "Our own words.",
		catalogOrigin: {
			catalogSlug: "review-ready-work",
			state: "EDITED_HERE",
			localEdits: [],
			offeredDigest: "sha256:offered-group",
		},
	});
	const offer: Wire<CatalogGroupAdoptionPreview> = {
		slug: "review-ready-work",
		disposition: "REUSE_EXISTING_GROUP",
		definition: {
			name: "Review-ready work",
			description: "Make each change easy to review.",
			icon: null,
			color: null,
		},
		practices: [],
		actions: [],
		etag: '"group-plan"',
	};

	it("shows the details it replaces, then resets with the group's own ETag", async () => {
		const seenIfMatch = vi.fn<(tag: string | null) => void>();
		server.use(
			http.get("*/workspaces/:workspaceSlug/practice-groups", () => HttpResponse.json([edited])),
			http.get("*/workspaces/:workspaceSlug/practice-catalog/adoption/groups/:slug", () =>
				HttpResponse.json(offer),
			),
			http.get("*/workspaces/:workspaceSlug/practice-groups/:groupSlug", () =>
				HttpResponse.json(edited, { headers: { ETag: '"group-reset-basis"' } }),
			),
			http.delete(
				"*/workspaces/:workspaceSlug/practice-groups/:groupSlug/catalog-customization",
				({ request }) => {
					seenIfMatch(request.headers.get("If-Match"));
					return HttpResponse.json({
						...edited,
						description: "Make each change easy to review.",
						catalogOrigin: { ...edited.catalogOrigin, state: "FROM_HEPHAESTUS" },
					});
				},
			),
		);

		renderRouteAt("/w/acme/admin/practices");
		fireEvent.click(
			await screen.findByRole(
				"button",
				{ name: "More actions for Review-ready work" },
				ROUTE_RENDER_WAIT,
			),
		);
		fireEvent.click(await screen.findByRole("menuitem", { name: "Reset to catalog" }));

		const dialog = await screen.findByRole("alertdialog", {
			name: "Reset “Review-ready work” to the catalog?",
		});
		const description = await within(dialog).findByRole("group", { name: "Description" });
		const versions = within(description).getAllByRole("term");
		expect(
			versions.map((term) => [term.textContent, term.nextElementSibling?.textContent]),
		).toStrictEqual([
			["Yours", "Our own words."],
			["Catalog", "Make each change easy to review."],
		]);
		expect(within(dialog).queryByRole("group", { name: "Name" })).toBeNull();
		expect(seenIfMatch).not.toHaveBeenCalled();

		fireEvent.click(within(dialog).getByRole("button", { name: "Reset to catalog" }));

		await waitFor(() => expect(seenIfMatch).toHaveBeenCalledWith('"group-reset-basis"'));
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull(), ROUTE_RENDER_WAIT);
	});

	it.each([
		{
			change: "changes",
			group: { ...edited, description: "Someone else's words." },
			description: "Someone else's words.",
		},
		{
			change: "changes and returns to the same text",
			group: edited,
			description: "Our own words.",
		},
	])(
		"requires comparison again when the group $change after it was shown",
		async ({ group: changed, description }) => {
			const seenIfMatch = vi.fn<(tag: string | null) => void>();
			let saved = edited;
			let etag = '"group-reset-basis"';
			server.use(
				http.get("*/workspaces/:workspaceSlug/practice-groups", () => HttpResponse.json([saved])),
				http.get("*/workspaces/:workspaceSlug/practice-catalog/adoption/groups/:slug", () =>
					HttpResponse.json(offer),
				),
				http.get("*/workspaces/:workspaceSlug/practice-groups/:groupSlug", () =>
					HttpResponse.json(saved, { headers: { ETag: etag } }),
				),
				http.delete(
					"*/workspaces/:workspaceSlug/practice-groups/:groupSlug/catalog-customization",
					({ request }) => {
						seenIfMatch(request.headers.get("If-Match"));
						return HttpResponse.json({ status: 412, title: "Group changed" }, { status: 412 });
					},
				),
			);

			renderRouteAt("/w/acme/admin/practices");
			fireEvent.click(
				await screen.findByRole(
					"button",
					{ name: "More actions for Review-ready work" },
					ROUTE_RENDER_WAIT,
				),
			);
			fireEvent.click(await screen.findByRole("menuitem", { name: "Reset to catalog" }));
			const dialog = await screen.findByRole("alertdialog");
			await within(dialog).findByText("Our own words.");
			saved = changed;
			etag = '"newer-basis"';
			fireEvent.click(within(dialog).getByRole("button", { name: "Reset to catalog" }));

			const refused = await within(dialog).findByRole("alert", {}, ROUTE_RENDER_WAIT);
			expect(refused.textContent).toContain("Nothing was reset.");
			await within(dialog).findByText(description);

			fireEvent.click(within(dialog).getByRole("button", { name: "Keep yours" }));
			await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
			expect(seenIfMatch).toHaveBeenCalledExactlyOnceWith('"group-reset-basis"');
		},
	);
});

describe("downloading a practice as files", () => {
	const practice = wirePractice({
		slug: "explain-the-change",
		definition: definitionOf({ name: "Explain the change", criteria: "Our criteria" }),
	});

	it("saves the ZIP archive that the server returns under the practice's slug", async () => {
		const requested = vi.fn<(slug: string) => void>();
		const archive = deferred();
		server.use(
			...practicesHandlers([practice]),
			http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/files", async ({ params }) => {
				requested(String(params.practiceSlug));
				await archive.promise;
				return new HttpResponse(new Blob(["zip"]), {
					headers: { "Content-Type": "application/zip" },
				});
			}),
		);

		renderRouteAt("/w/acme/admin/practices");
		await chooseAction("Explain the change", "Download as files");
		await waitFor(() => expect(requested).toHaveBeenCalledOnce());
		// A second press while the archive is on its way asks for nothing more.
		await chooseAction("Explain the change", "Download as files");
		archive.resolve();

		await waitFor(() =>
			expect(saveBlobFile).toHaveBeenCalledExactlyOnceWith(
				expect.any(Blob),
				"explain-the-change.zip",
			),
		);
		expect(requested).toHaveBeenCalledExactlyOnceWith("explain-the-change");
	});

	it("says that nothing changed when the download fails", async () => {
		server.use(
			...practicesHandlers([practice]),
			http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/files", () =>
				HttpResponse.json({ title: "Server error", status: 500 }, { status: 500 }),
			),
		);

		renderRouteAt("/w/acme/admin/practices");
		await chooseAction("Explain the change", "Download as files");

		await screen.findByText("We could not download the practice. Nothing was changed. Try again.");
	});
});

it("starts with fresh choices when switching between cached workspaces", async () => {
	server.use(
		...practicesHandlers([
			wirePractice({ slug: "small-changes", definition: definitionOf({ name: "Small changes" }) }),
		]),
	);
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme"), workspaceListItem("other")]),
		),
	);
	const { router } = renderRouteAtWithRouter("/w/other/admin/practices");
	const change = async (workspaceSlug: string) => {
		await act(async () => {
			await router.navigate({ to: "/w/$workspaceSlug/admin/practices", params: { workspaceSlug } });
		});
	};
	await screen.findByRole("button", { name: "More actions for Small changes" }, ROUTE_RENDER_WAIT);
	await change("acme");
	await screen.findByRole("button", { name: "More actions for Small changes" }, ROUTE_RENDER_WAIT);
	await userEvent.click(screen.getByRole("button", { name: "More actions for Small changes" }));
	await userEvent.click(await screen.findByRole("menuitem", { name: "Stop practice" }));
	await screen.findByRole("alertdialog");
	await change("other");
	expect(screen.queryByRole("alertdialog")).toBeNull();
});
