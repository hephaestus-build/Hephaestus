import { QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, renderHook, act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { assert, beforeAll, beforeEach, describe, expect, it, onTestFinished, vi } from "vitest";
import { usePracticeFeedbackModeMutations } from "@/areas/practices/hooks/use-practice-feedback-mode-mutations";
import { toast } from "@/lib/toast";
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

const manage = "/w/acme/practices/manage";
const individual = "/w/acme/practices/50/manage";
const workflow = "/w/acme/practices/50/workflow";
beforeAll(async () => loadRouteCode(manage, individual, workflow), ROUTE_RENDER_WAIT.timeout);

beforeEach(() => {
	server.use(...practiceSetupHandlers());
});

async function confirmDeletion() {
	fireEvent.click(await screen.findByRole("button", { name: "Delete group" }, ROUTE_RENDER_WAIT));
	const dialog = await screen.findByRole("alertdialog", { name: "Delete group “Delivery”?" });
	fireEvent.click(within(dialog).getByRole("button", { name: "Delete group" }));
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
	const client = renderRouteAt(manage);
	const actions = await screen.findByRole(
		"checkbox",
		{ name: "Choose Small changes" },
		ROUTE_RENDER_WAIT,
	);
	return { client, actions, delivery, practice, tags };
}

describe("deleting from the practice catalog", () => {
	it("uses the new group tag after moving a practice", async () => {
		const { client, actions, delivery, tags } = await groupedPractice();
		fireEvent.click(actions);
		await userEvent.click(screen.getByRole("combobox", { name: "Move to group" }));
		await userEvent.click(await screen.findByRole("option", { name: "Ungrouped" }));
		await waitFor(() => {
			expect(delivery.etag).toBe('"moved"');
			expect(client.isMutating()).toBe(0);
		});
		await confirmDeletion();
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
		await confirmDeletion();
		await waitFor(() => expect(tags).toStrictEqual(['"mode"']));
	});

	it("requires a fresh confirmation with the new tag after a group changes", async () => {
		const group = wireGroup("delivery", "Delivery", { etag: '"first"' });

		const replies = [
			HttpResponse.json({ status: 412, title: "Group changed" }, { status: 412 }),
			new HttpResponse(null, { status: 204 }),
		];
		const stale = vi.spyOn(toast, "error");
		const tags: (string | null)[] = [];
		server.use(
			http.get("*/workspaces/acme/practice-groups", () => HttpResponse.json([group])),
			http.delete("*/workspaces/acme/practice-groups/delivery", ({ request }) => {
				tags.push(request.headers.get("If-Match"));
				group.etag = '"second"';
				return replies.shift();
			}),
		);
		const client = renderRouteAt(manage);
		await confirmDeletion();
		await waitFor(() =>
			expect(stale).toHaveBeenCalledWith("This group changed. Check it before you delete it."),
		);
		await waitFor(() => expect(client.isFetching()).toBe(0));
		expect(tags).toStrictEqual(['"first"']);
		await confirmDeletion();
		await waitFor(() => expect(tags).toStrictEqual(['"first"', '"second"']));
	});
});

describe("practice catalog route", () => {
	it("keeps the catalog available while new reviews are paused", async () => {
		renderRouteAt(manage);

		await screen.findByRole("heading", { name: "Manage practices" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Enable practices" })).toBeNull();
	});

	it("restores the kind of work filter from the URL", async () => {
		const { router } = renderRouteAtWithRouter(`${manage}?practiceKind=scm.issue`);
		const kind = await screen.findByRole("combobox", { name: "Work type" }, ROUTE_RENDER_WAIT);
		expect(kind.textContent).toContain("Issue");
		expect(router.state.location.search.practiceKind).toBe("scm.issue");
	});

	it("stops a practice after the confirmation, shows a refusal, and resumes it", async () => {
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
		renderRouteAt(individual);
		const user = userEvent.setup();
		async function stop() {
			await user.click(
				await screen.findByRole("button", { name: "Practice actions" }, ROUTE_RENDER_WAIT),
			);
			await user.click(await screen.findByRole("menuitem", { name: "Stop practice" }));
			const dialog = await screen.findByRole("alertdialog", { name: "Stop Small changes?" });
			expect(screen.queryByRole("button", { name: "Resume practice" })).toBeNull();
			await user.click(within(dialog).getByRole("button", { name: "Stop practice" }));
		}
		await stop();
		await screen.findByText(refusal, {}, ROUTE_RENDER_WAIT);
		await stop();
		await user.click(
			await screen.findByRole("button", { name: "Resume practice" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("button", { name: "Practice actions" }, ROUTE_RENDER_WAIT);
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

		renderRouteAt(manage);
		fireEvent.click(
			await screen.findByRole("button", { name: "Order practices" }, ROUTE_RENDER_WAIT),
		);
		const refused = vi.spyOn(toast, "error");
		const handleName = { name: "Reorder Small changes" };
		const handle = await screen.findByRole("button", handleName, ROUTE_RENDER_WAIT);
		const deliveryPanel = handle.closest("[data-slot=accordion-panel]");
		const qualityTrigger = screen
			.getAllByRole("button", { name: /^Quality/u })
			.filter((button) => button.hasAttribute("aria-controls"))
			.find((button) => button.closest("table") === null);
		assert(qualityTrigger);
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

		await waitFor(() =>
			expect(refused).toHaveBeenCalledWith("Couldn’t move the practice. Try again."),
		);
		const restoredHandle = await inDelivery.findByRole("button", handleName);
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
		renderRouteAt(manage);
		const toggle = await screen.findByRole("button", { name: "Hide group" }, ROUTE_RENDER_WAIT);
		try {
			fireEvent.click(toggle);
			await waitFor(() =>
				expect(save).toHaveBeenCalledWith(expect.objectContaining({ shownToPeople: false })),
			);
			expect(toggle.textContent).toBe("Hide group");
		} finally {
			response.resolve();
		}
		await screen.findByText("Couldn’t update the group. Try again.");
		expect(toggle.textContent).toBe("Hide group");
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
			renderRouteAt(manage);
			await user.click(
				await screen.findByRole("button", { name: "Edit group" }, ROUTE_RENDER_WAIT),
			);
			const trigger = await screen.findByRole(
				"button",
				{ name: "Edit the icon and color for Review-ready work" },
				ROUTE_RENDER_WAIT,
			);

			try {
				await user.click(trigger);
				const choices = within(await screen.findByRole("group", { name: palette }));
				await user.click(choices.getByRole("button", { name: option }));
				await user.click(screen.getByRole("button", { name: "Save group" }));
				await waitFor(() => expect(writes).toStrictEqual([expect.objectContaining(change)]));
				expect(screen.getByRole("button", { name: "Saving…" })).not.toBeNull();
			} finally {
				response.resolve();
			}
			await waitFor(() => expect(screen.queryByRole("button", { name: "Saving…" })).toBeNull());
			await waitFor(() => expect(screen.queryByRole("dialog") === null).toBe(accepted));
			await waitFor(() =>
				expect(screen.queryAllByText("Couldn’t update the group. Try again.")).toHaveLength(
					Number(!accepted),
				),
			);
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

		renderRouteAt(manage);
		fireEvent.click(
			await screen.findByRole("button", { name: "Reset to catalog" }, ROUTE_RENDER_WAIT),
		);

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

			renderRouteAt(manage);
			fireEvent.click(
				await screen.findByRole("button", { name: "Reset to catalog" }, ROUTE_RENDER_WAIT),
			);
			const dialog = await screen.findByRole("alertdialog");
			await within(dialog).findByText("Our own words.");
			saved = changed;
			etag = '"newer-basis"';
			fireEvent.click(within(dialog).getByRole("button", { name: "Reset to catalog" }));

			const refused = await within(dialog).findByRole("alert", {}, ROUTE_RENDER_WAIT);
			expect(refused.textContent).toContain("Nothing was reset.");
			await within(dialog).findByText(description);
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
		server.use(
			...practicesHandlers([practice]),
			http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/files", ({ params }) => {
				requested(String(params.practiceSlug));
				return new HttpResponse(new Blob(["zip"]), {
					headers: { "Content-Type": "application/zip" },
				});
			}),
		);

		renderRouteAt(workflow);
		fireEvent.click(
			await screen.findByRole("button", { name: "Download files" }, ROUTE_RENDER_WAIT),
		);

		await waitFor(() =>
			expect(saveBlobFile).toHaveBeenCalledWith(expect.any(Blob), "explain-the-change.zip"),
		);
		expect(requested).toHaveBeenCalledWith("explain-the-change");
	});

	it("reports a refused download", async () => {
		server.use(
			...practicesHandlers([practice]),
			http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/files", () =>
				HttpResponse.json({ title: "Server error", status: 500 }, { status: 500 }),
			),
		);

		renderRouteAt(workflow);
		fireEvent.click(
			await screen.findByRole("button", { name: "Download files" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByText("Couldn’t download the practice. Try again.");
	});
});

async function choose() {
	return screen.findByRole("checkbox", { name: "Choose Small changes" }, ROUTE_RENDER_WAIT);
}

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
	const { router } = renderRouteAtWithRouter("/w/other/practices/manage");
	const change = async (workspaceSlug: string) => {
		await act(async () => {
			await router.navigate({
				to: "/w/$workspaceSlug/practices/manage",
				params: { workspaceSlug },
			});
		});
	};
	await choose();
	await change("acme");
	const first = await choose();
	await userEvent.click(first);
	expect(first.getAttribute("aria-checked")).toBe("true");
	await change("other");
	const second = await choose();
	expect(second.getAttribute("aria-checked")).toBe("false");
});
