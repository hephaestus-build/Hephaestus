import { focusManager } from "@tanstack/react-query";
import { act, screen } from "@testing-library/react";
import { HttpResponse, http } from "msw";

import type {
	ChangeKeysRequest,
	CreateLearningEntryRequest,
	LearningContent,
	LearningDraft,
	ManagedLearningEntry,
	PublishLearningDraftRequest,
	ReviewSettings,
	SaveLearningDraftRequest,
	SetLearningStateRequest,
	WorkspaceMembership,
} from "@/api/types.gen";
import { problemType, type ProblemTypeSlug } from "@/lib/problem-detail";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { ROUTE_RENDER_WAIT } from "@/test/router-harness";

import { catalogEntryByKey, catalogListItems } from "./catalog/catalog-examples";
import {
	exampleActivities,
	exampleEntry,
	exampleOutcomes,
	exampleResources,
} from "./learning-examples";
import {
	catalogItems,
	entryByKey,
	entryVersions,
	managedEntries,
	offeredPractice,
	otherAdmin,
	practiceText,
	releases,
} from "./manage-examples";

export const MANAGE = "/w/acme/admin/learning";
export const API = "*/workspaces/acme/learning";
/** In use, with a draft at revision 3 and version 3. */
export const WITH_DRAFT = "keep-each-commit-to-one-logical-change";
/** In use, without a draft, with version 3. */
export const PUBLISHED = "keep-the-issue-to-one-concern";

export const refused = (slug: ProblemTypeSlug, rest: object = {}) =>
	HttpResponse.json(
		{ type: problemType(slug), title: "Conflict", status: 409, ...rest },
		{ status: 409 },
	);

const notFound = () => HttpResponse.json({ title: "Not Found", status: 404 }, { status: 404 });

export function serveWorkspace(role: WorkspaceMembership["role"]) {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme", () => HttpResponse.json(workspaceListItem("acme"))),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership(role)),
		),
		http.get("*/workspaces/:workspaceSlug/mentoring/conversations/:conversation", () => notFound()),
		http.get("*/workspaces/:workspaceSlug/mentoring/*", () => notFound()),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
	);
}

/** Every read of Learning, for a member and for an admin. */
export const learningReads = [
	http.get(`${API}/outcomes`, () => HttpResponse.json(exampleOutcomes)),
	http.get(`${API}/activities`, () => HttpResponse.json(exampleActivities)),
	http.get(`${API}/resources`, () => HttpResponse.json(exampleResources)),
	http.get<{ key: string }>(`${API}/entries/:key`, ({ params: { key } }) =>
		[...exampleOutcomes, ...exampleActivities, ...exampleResources].some(
			(entry) => entry.key === key,
		)
			? HttpResponse.json(exampleEntry(key))
			: notFound(),
	),
	http.get(`${API}/entries`, () => HttpResponse.json(managedEntries)),
	http.get<{ key: string }>(`${API}/entries/:key/draft`, ({ params: { key } }) =>
		HttpResponse.json({
			...practiceText,
			placeHidden: false,
			name: entryByKey(key).name,
			...entryByKey(key).draft,
		}),
	),
	http.get(`${API}/entries/:key/versions`, () => HttpResponse.json(entryVersions)),
	http.get<{ key: string; number: string }>(
		`${API}/entries/:key/versions/:number`,
		({ params: { key, number } }) =>
			HttpResponse.json({
				...practiceText,
				placeHidden: false,
				name: entryByKey(key).name,
				number: Number(number),
			}),
	),
	http.get(`${API}/catalog`, () => HttpResponse.json(catalogItems)),
	http.get(`${API}/catalog/:key`, () => HttpResponse.json(offeredPractice)),
	http.get(`${API}/releases`, () => HttpResponse.json(releases)),
	http.get("*/workspaces/acme/plans/goals", () => HttpResponse.json([])),
	// The page of a practice says whether a workflow checks work against it.
	http.get("*/workspaces/acme/workflows", () => HttpResponse.json([])),
	http.get("*/workspaces/acme/admin/review-settings", () =>
		HttpResponse.json({
			etag: '"0"',
			on: true,
			offForOrganization: false,
			generatedPaths: {},
			reviewScope: {
				people: "ALL",
				repositories: "ALL",
				accountIds: [],
				selectedRepositories: [],
			},
			scopeSummary: {
				monitoredRepositories: 0,
				selectedRepositories: 0,
				eligiblePeople: 0,
				selectedPeople: 0,
				recentReviewVolume: 0,
				estimateWindowDays: 30,
			},
		} satisfies ReviewSettings),
	),
];

/** The catalog of the instance, for its admins. */
export const catalogReads = [
	http.get("*/admin/learning-catalog/entries", () => HttpResponse.json(catalogListItems)),
	http.get<{ key: string }>("*/admin/learning-catalog/entries/:key", ({ params: { key } }) =>
		HttpResponse.json(catalogEntryByKey(key)),
	),
];

/** The pages that a member reads. */
export function serveLearning() {
	serveWorkspace("MEMBER");
	server.use(...learningReads);
}

/** The learning of one workspace as the server holds it. A test changes it to play another admin. */
export function serveManage() {
	const held = {
		entries: managedEntries,
		drafts: new Map<string, LearningDraft>(
			managedEntries.flatMap(({ key, name, draft }) =>
				draft === null ? [] : [[key, { ...practiceText, placeHidden: false, name, ...draft }]],
			),
		),
		published: new Map<string, LearningContent>(),
		draftReads: 0,
		listReads: 0,
		/** A test holds the read of a draft open to stand between two answers. */
		draftGate: Promise.resolve(),
		/** Every write, with its body or its query. */
		writes: [] as [string, unknown][],
	};
	const entryOf = (key: string) => {
		const found = held.entries.find((entry) => entry.key === key);
		if (found === undefined) {
			throw new Error(`The server has no entry ${key}`);
		}
		return found;
	};
	const textOf = (key: string): LearningContent =>
		held.published.get(key) ?? {
			...practiceText,
			name: entryOf(key).name,
			pictures: [],
			page: "Text.",
		};
	const change = (key: string, rest: Partial<ManagedLearningEntry>) => {
		held.entries = held.entries.map((entry) => (entry.key === key ? { ...entry, ...rest } : entry));
	};
	const keep = (key: string, content: LearningContent, revision: number, by = otherAdmin) => {
		const info = { revision, updatedAt: new Date("2027-01-02T10:00:00Z"), updatedBy: by };
		const draft = { ...content, placeHidden: false, ...info };
		held.drafts.set(key, draft);
		change(key, { draft: info });
		return draft;
	};
	const answer = (key: string) => {
		const { kind, type, state, currentVersion } = entryOf(key);
		return HttpResponse.json({
			...textOf(key),
			placeHidden: false,
			key,
			kind,
			type,
			state,
			icon: null,
			color: null,
			helpsWith: [],
			helpedBy: [],
			version: currentVersion,
			publishedAt: "2027-01-02T10:00:00Z",
		});
	};
	serveWorkspace("ADMIN");
	server.use(...learningReads);
	server.use(
		http.get(`${API}/entries`, () => {
			held.listReads += 1;
			return HttpResponse.json(held.entries);
		}),
		http.post<never, CreateLearningEntryRequest>(`${API}/entries`, async ({ request }) => {
			const body = await request.json();
			held.writes.push(["create", body]);
			held.entries = [
				...held.entries,
				{
					...entryOf(PUBLISHED),
					key: body.key,
					type: body.type,
					name: body.content.name,
					state: "DRAFT",
					origin: "OWN",
					currentVersion: null,
					helpsWith: [],
				},
			];
			keep(body.key, body.content, 7);
			return new HttpResponse(null, { status: 201 });
		}),
		http.get<{ key: string }>(`${API}/entries/:key/draft`, async ({ params }) => {
			held.draftReads += 1;
			await held.draftGate;
			const draft = held.drafts.get(params.key);
			return draft === undefined ? notFound() : HttpResponse.json(draft);
		}),
		http.put<{ key: string }, SaveLearningDraftRequest>(
			`${API}/entries/:key/draft`,
			async ({ params: { key }, request }) => {
				const body = await request.json();
				held.writes.push(["save", body]);
				const draft = held.drafts.get(key);
				if ((draft?.revision ?? null) !== body.expectedRevision) {
					return refused("changed-since-shown", {
						reason: draft === undefined ? "GONE" : "CHANGED",
						updatedBy: draft?.updatedBy,
						updatedAt: draft?.updatedAt,
					});
				}
				if (draft === undefined && entryOf(key).currentVersion !== body.currentVersion) {
					return refused("changed-since-shown");
				}
				return HttpResponse.json(keep(key, body.content, (draft?.revision ?? 0) + 1));
			},
		),
		http.delete<{ key: string }>(`${API}/entries/:key/draft`, ({ params: { key }, request }) => {
			held.writes.push(["discard", new URL(request.url).search]);
			held.drafts.delete(key);
			change(key, { draft: null });
			return new HttpResponse(null, { status: 204 });
		}),
		http.post<{ key: string }, PublishLearningDraftRequest>(
			`${API}/entries/:key/draft/publish`,
			async ({ params: { key }, request }) => {
				const body = await request.json();
				held.writes.push(["publish", body]);
				const draft = held.drafts.get(key);
				if (draft?.revision !== body.expectedRevision) {
					return refused("changed-since-shown", { reason: "GONE" });
				}
				if (draft.page?.includes("<script>") === true) {
					return HttpResponse.json(
						{ status: 400, title: "Invalid request", detail: "The page holds HTML. Remove it." },
						{ status: 400 },
					);
				}
				const {
					revision: _revision,
					updatedAt: _at,
					updatedBy: _by,
					placeHidden: _placeHidden,
					...text
				} = draft;
				held.published.set(key, text);
				held.drafts.delete(key);
				change(key, {
					draft: null,
					name: text.name,
					state: "ACTIVE",
					currentVersion: (entryOf(key).currentVersion ?? 0) + 1,
				});
				return answer(key);
			},
		),
		http.get<{ key: string; number: string }>(
			`${API}/entries/:key/versions/:number`,
			({ params: { key, number } }) =>
				HttpResponse.json({
					...textOf(key),
					placeHidden: false,
					number: Number(number),
				}),
		),
		http.post<{ key: string; number: string }>(
			`${API}/entries/:key/versions/:number/use`,
			async ({ params: { key, number }, request }) => {
				held.writes.push([`use ${number}`, await request.json()]);
				held.published.set(key, { ...textOf(key), summary: "The earlier summary." });
				change(key, { currentVersion: Number(number) });
				return answer(key);
			},
		),
		http.patch<{ key: string }, SetLearningStateRequest>(
			`${API}/entries/:key/state`,
			async ({ params: { key }, request }) => {
				const { state } = await request.json();
				held.writes.push([`state of ${key}`, state]);
				change(key, { state });
				return new HttpResponse(null, { status: 204 });
			},
		),
		http.put<never, ChangeKeysRequest>(`${API}/outcomes/order`, async ({ request }) => {
			held.writes.push(["order", await request.json()]);
			return new HttpResponse(null, { status: 204 });
		}),
		http.put<{ key: string }, ChangeKeysRequest>(
			`${API}/entries/:key/helps-with`,
			async ({ params: { key }, request }) => {
				held.writes.push([`what ${key} helps with`, await request.json()]);
				return new HttpResponse(null, { status: 204 });
			},
		),
		http.delete<{ key: string }>(`${API}/entries/:key`, ({ params: { key }, request }) => {
			held.writes.push(["delete", new URL(request.url).search]);
			held.entries = held.entries.filter((entry) => entry.key !== key);
			return new HttpResponse(null, { status: 204 });
		}),
	);
	return { held, change, keep };
}

export const byRole = async (...query: Parameters<typeof screen.findByRole>) =>
	screen.findByRole(query[0], query[1], ROUTE_RENDER_WAIT);

/** The admin comes back to the tab, so the page reads again what it shows. */
export function comeBack() {
	act(() => {
		focusManager.setFocused(false);
		focusManager.setFocused(true);
	});
	focusManager.setFocused(undefined);
}
