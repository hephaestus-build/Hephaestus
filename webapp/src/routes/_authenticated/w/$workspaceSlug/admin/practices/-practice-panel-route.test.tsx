import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";

import { getPracticeWorkflowQueryKey } from "@/api/@tanstack/react-query.gen";
import type { Practice, PracticeReleaseProposal, PracticeWorkflow } from "@/api/types.gen";
import { zSavePracticeDraftRequest } from "@/api/zod.gen";
import { mockDefinitionOptions } from "@/areas/practices/admin/practice-editor/fixtures";
import { releaseProposal } from "@/areas/practices/admin/practices/fixtures";
import { removedPackage } from "@/components/practice-vocabulary/practice-package-fixtures";
import type { Wire } from "@/lib/dates";
import { currentDefinition } from "@/lib/practice-definition";
import { problemType } from "@/lib/problem-detail";
import { definitionOf } from "@/mocks/fixtures/practice";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { ACROSS_WORKSPACE_TILES } from "@/stories/practices-across-the-workspace-story-data";
import { expectPendingRetry, holdReadRetry } from "@/test/read-retry";
import {
	ROUTE_RENDER_WAIT,
	renderRouteAtWithRouter,
	renderRouteAt,
	loadRouteCode,
} from "@/test/router-harness";

import { practiceSetupHandlers, wireGroup, wirePractice } from "./-practice-server";

const guide = "/w/acme/practices/50";
const versions = `${guide}/versions`;
const editor = `${guide}?editGuide=true`;
const list = "/w/acme/practices?view=workspace";
const adminRead = "*/workspaces/acme/practice-pages/50/admin";
const definitionRead = "*/workspaces/acme/practices/definition-options";

beforeAll(async () => loadRouteCode(guide, versions, list), ROUTE_RENDER_WAIT.timeout);

function practicePageHandlers(practice: Wire<Practice>) {
	const { id, slug, currentVersion } = practice;
	const workflow = {
		practiceSlug: slug,
		practiceState: "ACTIVE",
		expectedVersionId: currentVersion.id,
		current: currentVersion,
		choices: [],
		changedFields: [],
		targets: [],
	} satisfies Wire<PracticeWorkflow>;
	return [
		http.get("*/workspaces/:workspaceSlug/practice-pages/admin", () =>
			HttpResponse.json([practice]),
		),
		http.get(`*/workspaces/:workspaceSlug/practice-pages/${id}/admin`, () =>
			HttpResponse.json(practice),
		),
		http.get(`*/workspaces/:workspaceSlug/practices/${slug}`, () => HttpResponse.json(practice)),
		http.get(`*/workspaces/:workspaceSlug/practices/${slug}/workflow`, () =>
			HttpResponse.json(workflow),
		),
		http.get(`*/workspaces/:workspaceSlug/practices/${slug}/versions`, () =>
			HttpResponse.json([currentVersion]),
		),
	];
}

beforeEach(() => {
	server.use(
		...practiceSetupHandlers(),
		http.get(
			"*/workspaces/:workspaceSlug/conversation",
			() => new HttpResponse(null, { status: 404 }),
		),
		http.get("*/workspaces/:workspaceSlug/practices/feedback-modes", () =>
			HttpResponse.json({
				automatic: 1,
				automaticWorkCopyOff: 0,
				defaultMode: "AUTOMATIC",
				defaultModeChosen: true,
				defaultWorkCopyEnabled: true,
				off: 0,
				onRequest: 0,
			}),
		),
		http.get("*/workspaces/:workspaceSlug/feedback-settings", () =>
			HttpResponse.json({ etag: '"1"', deliveryStatus: "ACTIVE" }),
		),
		http.get("*/workspaces/:workspaceSlug/practices/tiles", () =>
			HttpResponse.json(ACROSS_WORKSPACE_TILES),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/overview", ({ request }) => {
			const range = new URL(request.url).searchParams;
			return HttpResponse.json({
				bucket: "DAY",
				from: range.get("from"),
				to: range.get("to"),
				practices: [],
				results: null,
				resultsMarkedIncorrect: 0,
				feedback: null,
				reviews: { cancelled: 0, complete: 0, failed: 0, partial: 0, queued: 0, running: 0 },
				buckets: [],
			});
		}),
		http.get("*/workspaces/:workspaceSlug/practices/results", () =>
			HttpResponse.json({ content: [], page: 0, size: 25, totalElements: 0, totalPages: 0 }),
		),
		http.get("*/workspaces/:workspaceSlug/practice-pages", () => HttpResponse.json([])),
		http.get(
			"*/workspaces/:workspaceSlug/practice-pages/50",
			() => new HttpResponse(null, { status: 404 }),
		),
		http.get("*/workspaces/:workspaceSlug/practices/workspace-overview", () =>
			HttpResponse.json({
				groups: [],
				includesEarlierReviews: false,
				openFeedback: { yours: 0, middle: null },
			}),
		),
	);
});

it("keeps the editor Retry focused until the definition options are available", async () => {
	const practice = wirePractice({
		slug: "explain-the-change",
		definition: definitionOf({ name: "Explain the change" }),
	});
	server.use(...practicePageHandlers(practice));
	const options = holdReadRetry(definitionRead, () => HttpResponse.json(mockDefinitionOptions));
	renderRouteAt(editor);
	const retry = await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);
	try {
		await expectPendingRetry(retry, options.readCount);
	} finally {
		options.finish();
	}
	await screen.findByRole("textbox", { name: /^Name/u }, ROUTE_RENDER_WAIT);
});

it("keeps the practice Retry focused until the read refuses access", async () => {
	const practice = holdReadRetry(adminRead, () =>
		HttpResponse.json({ status: 403 }, { status: 403 }),
	);
	renderRouteAt(guide);
	const retry = await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);
	try {
		await expectPendingRetry(retry, practice.readCount);
	} finally {
		practice.finish();
	}
	await screen.findByText("We could not find this practice", undefined, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("button", { name: "Edit guide and details" })).toBeNull();
});

describe("resetting a practice to the catalog after declining its update", () => {
	const ours = definitionOf({ name: "Explain the change", criteria: "Our criteria" });
	const offered = { ...ours, criteria: "New catalog criteria" };
	const declined = wirePractice({
		slug: "explain-the-change",
		definition: ours,
		versionId: "803",
		versionNumber: 3,
		catalogOrigin: {
			catalogSlug: "explain-the-change",
			state: "EDITED_HERE",
			localEdits: ["CRITERIA"],
			offeredDigest: "sha256:offered",
		},
	});
	const proposal: Wire<PracticeReleaseProposal> = {
		...releaseProposal(),
		packageChanges: removedPackage,
		practiceSlug: "explain-the-change",
		currentVersionId: "803",
		base: offered,
		current: ours,
		offered,
		offeredDigest: "sha256:offered",
		etag: "reset-basis",
		fields: [
			{
				field: "CRITERIA",
				changedLocally: true,
				suggestion: "CURRENT",
				offeredChanged: false,
				conflict: false,
			},
		],
	};

	it("shows the concrete difference, then saves the catalog's version as a new version", async () => {
		const seenIfMatch = vi.fn<(tag: string | null) => void>();
		const reset = wirePractice({
			slug: "explain-the-change",
			definition: offered,
			versionId: "804",
			versionNumber: 4,
			catalogOrigin: { ...declined.catalogOrigin, state: "FROM_HEPHAESTUS", localEdits: [] },
		});
		server.use(
			...practicePageHandlers(declined),
			http.post("*/workspaces/:workspaceSlug/practices/releases/:slug/preview", () =>
				HttpResponse.json(proposal),
			),
			http.delete(
				"*/workspaces/:workspaceSlug/practices/:practiceSlug/catalog-customization",
				({ request }) => {
					expect(new URL(request.url).searchParams.get("expectedVersionId")).toBe("803");
					seenIfMatch(request.headers.get("If-Match"));
					server.use(...practicePageHandlers(reset));
					return HttpResponse.json(reset);
				},
			),
		);

		renderRouteAt(versions);
		fireEvent.click(
			await screen.findByRole("button", { name: "Reset to catalog" }, ROUTE_RENDER_WAIT),
		);

		const dialog = await screen.findByRole("alertdialog", {
			name: "Reset “Explain the change” to the catalog?",
		});
		const criteria = await within(dialog).findByRole("group", { name: "Review criteria" });
		within(dialog).getByText("Resetting removes the workflow package from this practice");
		within(dialog).getByText("prompts/check.md");
		expect(within(criteria).getByText("Yours").nextElementSibling?.textContent).toBe(
			"Our criteria",
		);
		expect(within(criteria).getByText("Catalog").nextElementSibling?.textContent).toBe(
			"New catalog criteria",
		);
		within(dialog).getByText(/saved as a new version/u);
		expect(seenIfMatch).not.toHaveBeenCalled();

		fireEvent.click(within(dialog).getByRole("button", { name: "Reset to catalog" }));

		await waitFor(() => expect(seenIfMatch).toHaveBeenCalledWith('"reset-basis"'));
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull(), ROUTE_RENDER_WAIT);
		await screen.findByText("Version 4 · In use", undefined, ROUTE_RENDER_WAIT);
		await screen.findByText("Same as the catalog", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Reset to catalog" })).toBeNull();
	});

	it("keeps the practice and shows the new comparison when the offer changed meanwhile", async () => {
		server.use(
			...practicePageHandlers(declined),
			http.post(
				"*/workspaces/:workspaceSlug/practices/releases/:slug/preview",
				() => HttpResponse.json(proposal),
				{ once: true },
			),
			http.post("*/workspaces/:workspaceSlug/practices/releases/:slug/preview", () =>
				HttpResponse.json({
					...proposal,
					offered: { ...offered, criteria: "Newer catalog criteria" },
					etag: "newer-basis",
				}),
			),
			http.delete("*/workspaces/:workspaceSlug/practices/:practiceSlug/catalog-customization", () =>
				HttpResponse.json(
					{ title: "Practice release changed", status: 412, detail: "The offer changed." },
					{ status: 412 },
				),
			),
		);

		renderRouteAt(versions);
		fireEvent.click(
			await screen.findByRole("button", { name: "Reset to catalog" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog");
		fireEvent.click(await within(dialog).findByRole("button", { name: "Reset to catalog" }));

		const refused = await within(dialog).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(refused.textContent).toContain("Nothing was reset.");
		await within(dialog).findByText("Newer catalog criteria");
		screen.getByText("Version 3 · In use");
	});
});

describe("editing a workspace practice", () => {
	const practice = wirePractice({
		slug: "keep-the-change-reviewable",
		definition: definitionOf(),
		groupSlug: "review-ready-work",
		versionId: "701",
	});

	beforeEach(() => {
		server.use(
			...practicePageHandlers(practice),
			http.get("*/workspaces/:workspaceSlug/practice-groups", () =>
				HttpResponse.json([
					wireGroup("review-ready-work", "Review-ready work"),
					wireGroup("testing", "Testing what changed", { position: 1 }),
				]),
			),
		);
	});

	it("loads the editor from the destination workspace for the same practice identifier", async () => {
		const other = wirePractice({
			slug: practice.slug,
			definition: definitionOf({ name: "Another workspace" }),
			groupSlug: practice.groupSlug,
		});
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme"), workspaceListItem("other")]),
			),
			http.get("*/workspaces/other/practice-pages/50/admin", () => HttpResponse.json(other)),
			http.get(`*/workspaces/other/practices/${practice.slug}/workflow`, () =>
				HttpResponse.json({
					practiceSlug: practice.slug,
					practiceState: "ACTIVE",
					expectedVersionId: other.currentVersion.id,
					current: other.currentVersion,
					choices: [],
					changedFields: [],
					targets: [],
				} satisfies Wire<PracticeWorkflow>),
			),
		);
		const { router } = renderRouteAtWithRouter(editor);
		await screen.findByDisplayValue(currentDefinition(practice).name, undefined, ROUTE_RENDER_WAIT);
		const open = async (workspaceSlug: string) => {
			await act(async () => {
				await router.navigate({
					to: "/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}",
					params: { workspaceSlug, practiceId: "50" },
					search: { editGuide: true },
				});
			});
		};
		await open("other");
		await screen.findByDisplayValue("Another workspace", undefined, ROUTE_RENDER_WAIT);
		await open("acme");
		await screen.findByDisplayValue(currentDefinition(practice).name, undefined, ROUTE_RENDER_WAIT);
	});

	async function chooseMove() {
		renderRouteAt(list);
		await userEvent.click(
			await screen.findByRole("button", { name: "Edit list" }, ROUTE_RENDER_WAIT),
		);
		await userEvent.click(
			screen.getByRole("checkbox", { name: `Choose ${currentDefinition(practice).name}` }),
		);
		await userEvent.click(screen.getByRole("combobox", { name: "Move to group" }));
		await userEvent.click(await screen.findByRole("option", { name: "Testing what changed" }));
	}

	it("moves a practice from the list without changing the saved definition", async () => {
		const changed = { ...practice, groupSlug: "testing" };
		const moves = vi.fn();
		server.use(
			http.patch(`*/workspaces/acme/practices/${practice.slug}/group`, async ({ request }) => {
				moves(await request.json());
				server.use(...practicePageHandlers(changed));
				return HttpResponse.json([
					{ slug: changed.slug, groupSlug: changed.groupSlug, position: 0 },
				]);
			}),
		);
		await chooseMove();
		await waitFor(() => expect(moves).toHaveBeenCalledWith({ groupSlug: "testing", position: 0 }));
		const destination = within(
			await screen.findByRole("list", { name: "Testing what changed" }, ROUTE_RENDER_WAIT),
		);
		await destination.findByRole(
			"link",
			{ name: currentDefinition(practice).name },
			ROUTE_RENDER_WAIT,
		);
		destination.getByText("In use · Version 1");
	});

	it("keeps the original group when the destination disappears", async () => {
		server.use(
			http.patch(`*/workspaces/acme/practices/${practice.slug}/group`, () =>
				HttpResponse.json(
					{
						title: "Not Found",
						status: 404,
						detail: "The selected practice group no longer exists.",
					},
					{ status: 404 },
				),
			),
		);
		await chooseMove();
		await screen.findByText(
			"We could not move the practice. Try again.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		const originalGroup = within(screen.getByRole("list", { name: "Review-ready work" }));
		originalGroup.getByRole("link", { name: currentDefinition(practice).name });
	});

	it("saves a human reason without a code as a version waiting for publication", async () => {
		const definition = definitionOf({
			reviewedBy: {
				by: "PEOPLE",
				humanReason: { code: "SERVER_REASON", description: "Discussed off the work." },
				limits: [],
			},
		});
		const candidate = {
			...practice.currentVersion,
			id: "702",
			number: 2,
			definition,
			status: {
				state: "DRAFT",
				needsExpectation: false,
				removed: false,
				testState: "NOT_TESTED",
				workflow: { kind: "MANUAL", itemKind: practice.kind },
			},
		} satisfies Wire<Practice["currentVersion"]>;
		const saved = vi.fn();
		server.use(
			http.put(
				`*/workspaces/:workspaceSlug/practice-drafts/${practice.slug}`,
				async ({ request }) => {
					saved(zSavePracticeDraftRequest.parse(await request.json()));
					server.use(
						http.get(`*/workspaces/:workspaceSlug/practices/${practice.slug}/workflow`, () =>
							HttpResponse.json({
								practiceSlug: practice.slug,
								practiceState: "ACTIVE",
								expectedVersionId: practice.currentVersion.id,
								current: practice.currentVersion,
								candidate,
								choices: [],
								changedFields: [],
								targets: [],
							} satisfies Wire<PracticeWorkflow>),
						),
					);
					return HttpResponse.json([
						{
							slug: practice.slug,
							name: definition.name,
							kind: practice.kind,
							state: "ACTIVE",
							current: false,
							versionId: candidate.id,
							versionNumber: candidate.number,
							etag: practice.etag,
							warnings: [],
						},
					]);
				},
			),
		);
		renderRouteAt(editor);
		fireEvent.click(await screen.findByRole("radio", { name: /^People/u }, ROUTE_RENDER_WAIT));
		fireEvent.change(screen.getByRole("textbox", { name: /Why do people review it/u }), {
			target: { value: "Discussed off the work." },
		});
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await screen.findByRole("heading", { name: "Version 2" }, ROUTE_RENDER_WAIT);
		const body = zSavePracticeDraftRequest.parse(saved.mock.calls[0]?.[0]);
		expect(body.expectedVersionId).toBe("701");
		expect(body.definition?.reviewedBy).toStrictEqual({
			by: "PEOPLE",
			humanReason: { description: "Discussed off the work." },
			limits: [],
		});
	});

	it("keeps stale edits until the admin chooses to load the latest version", async () => {
		const newer = {
			...practice,
			currentVersion: {
				...practice.currentVersion,
				id: "702",
				number: 2,
				name: "Their name",
				definition: { ...currentDefinition(practice), name: "Their name" },
			},
		};
		const requests = vi.fn();
		server.use(
			http.put(
				`*/workspaces/:workspaceSlug/practice-drafts/${practice.slug}`,
				async ({ request }) => {
					requests(zSavePracticeDraftRequest.parse(await request.json()));
					return HttpResponse.json(
						{
							type: problemType("practice-version-changed"),
							title: "Practice version changed",
							status: 409,
						},
						{ status: 409 },
					);
				},
			),
		);
		const client = renderRouteAt(editor);
		fireEvent.change(await screen.findByRole("textbox", { name: /Name/u }, ROUTE_RENDER_WAIT), {
			target: { value: "My name" },
		});
		server.use(...practicePageHandlers(newer));
		await act(async () => {
			await client.refetchQueries({
				queryKey: getPracticeWorkflowQueryKey({
					path: { workspaceSlug: "acme", practiceSlug: practice.slug },
				}),
			});
		});
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await screen.findByText("Someone saved a newer version", undefined, ROUTE_RENDER_WAIT);
		screen.getByDisplayValue("My name");
		expect(requests).toHaveBeenCalledWith(expect.objectContaining({ expectedVersionId: "701" }));
		await userEvent.click(screen.getByRole("button", { name: "Load latest version" }));
		await screen.findByDisplayValue("Their name", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Someone saved a newer version")).toBeNull();
	});
});
