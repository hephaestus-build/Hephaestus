import { describe, expect, it } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";

import type { ConnectionSyncStatus, IntegrationCatalogEntry, SyncJob } from "@/api/types.gen";

import {
	syncFact,
	setupSources,
	progressConnection,
	setupUnreadable,
	type WorkspaceSetupFacts,
	workspaceSetupRows,
} from "./workspace-setup";

const source = {
	reference: exampleReference({
		provider: "GITHUB",
		kind: "tool",
		id: "3",
		sourceKey: "3",
		title: "GitHub",
	}),
	active: true,
	usable: true,
	selected: true,
	ready: true,
	failed: false,
};
const ready: WorkspaceSetupFacts = {
	sources: [{ ...source, progress: { status: "synced", total: 1 } }],
	practiceReviews: { status: "on", automatic: true, onRequest: false },
	practices: { status: "known", chosen: 3 },
	reviewModel: { status: "known", serves: true },
	feedbackMode: {
		status: "known",
		onRequest: 0,
		automatic: 3,
		automaticWorkCopyOff: 0,
		off: 0,
		defaultMode: "AUTOMATIC",
		defaultModeChosen: true,
		defaultWorkCopyEnabled: true,
	},
	firstReview: { status: "none" },
};

const statusOf = (facts: WorkspaceSetupFacts) =>
	Object.fromEntries(workspaceSetupRows(facts).map((row) => [row.id, row.status]));

// Every Automatic practice has its copy off; the workspace switch varies.
const automaticAllOffRow = (defaultWorkCopyEnabled: boolean) =>
	workspaceSetupRows({
		...ready,
		feedbackMode: {
			status: "known",
			onRequest: 0,
			automatic: 0,
			automaticWorkCopyOff: 3,
			off: 0,
			defaultMode: "AUTOMATIC",
			defaultModeChosen: true,
			defaultWorkCopyEnabled,
		},
	}).find((candidate) => candidate.id === "feedbackMode");

describe("workspace setup summary", () => {
	it("marks every row done once members can get reviews, except the first review still to do", () => {
		expect(statusOf(ready)).toStrictEqual({
			sources: "done",
			practiceReviews: "done",
			practices: "done",
			reviewModel: "done",
			feedbackMode: "done",
			firstReview: "to-do",
		});
	});

	it.each([
		["sources", "to-do", { sources: [] }],
		[
			"sources",
			"to-do",
			{ sources: [{ ...source, ready: false, selected: false, progress: { status: "empty" } }] },
		],
		[
			"sources",
			"in-progress",
			{ sources: [{ ...source, ready: false, progress: { status: "syncing", percent: 40 } }] },
		],
		[
			"sources",
			"in-progress",
			{ sources: [{ ...source, ready: false, progress: { status: "waiting" } }] },
		],
		["practiceReviews", "to-do", { practiceReviews: { status: "off" } }],
		[
			"practiceReviews",
			"to-do",
			{ practiceReviews: { status: "on", automatic: false, onRequest: false } },
		],
		["practices", "to-do", { practices: { status: "known", chosen: 0 } }],
		["reviewModel", "to-do", { reviewModel: { status: "known", serves: false } }],
	] satisfies [keyof WorkspaceSetupFacts, string, Partial<WorkspaceSetupFacts>][])(
		"leaves %s open as %s while members cannot get reviews",
		(id, status, change) => {
			expect(statusOf({ ...ready, ...change })[id]).toBe(status);
		},
	);

	it("marks a fact incomplete where only some members or some work miss out", () => {
		const partial: WorkspaceSetupFacts = {
			...ready,
			practiceReviews: { status: "on", automatic: false, onRequest: true },
		};
		expect(statusOf(partial)).toMatchObject({ practiceReviews: "incomplete" });
	});

	it("never reads an unknown fact as set up", () => {
		const unknown: WorkspaceSetupFacts = { ...ready, sources: undefined };
		expect(statusOf(unknown).sources).toBe("unknown");
		expect(setupUnreadable(unknown)).toBe(false);
	});

	it("is unreadable only when no fact could be read", () => {
		const nothing: WorkspaceSetupFacts = {
			practiceReviews: { status: "unknown" },
			practices: { status: "unknown" },
			reviewModel: { status: "unknown" },
			feedbackMode: { status: "unknown" },
			firstReview: { status: "unknown" },
		};
		expect(setupUnreadable(nothing)).toBe(true);
	});

	it("names the feedback mode the first practices get while there are none", () => {
		const row = workspaceSetupRows({
			...ready,
			feedbackMode: {
				status: "known",
				onRequest: 0,
				automatic: 0,
				automaticWorkCopyOff: 0,
				off: 0,
				defaultMode: "AUTOMATIC",
				defaultModeChosen: true,
				defaultWorkCopyEnabled: true,
			},
		}).find((candidate) => candidate.id === "feedbackMode");
		expect(row?.summary).toMatch(/^Automatic\. /u);
		expect(row?.status).toBe("done");
	});

	it("marks the step done once a default mode is chosen, and says whether copies post on the work", () => {
		expect(automaticAllOffRow(false)?.status).toBe("done");
		expect(automaticAllOffRow(false)?.summary).toMatch(
			/Hephaestus posts no copies on the work\.$/u,
		);
		// A group or practice turned the copy off for every Automatic practice, under a workspace that has it on.
		expect(automaticAllOffRow(true)?.summary).toMatch(/Hephaestus posts no copies on the work\.$/u);
	});

	it("says for how many Automatic practices copies post on the work", () => {
		const row = workspaceSetupRows({
			...ready,
			feedbackMode: {
				status: "known",
				onRequest: 0,
				automatic: 2,
				automaticWorkCopyOff: 1,
				off: 0,
				defaultMode: "AUTOMATIC",
				defaultModeChosen: true,
				defaultWorkCopyEnabled: true,
			},
		}).find((candidate) => candidate.id === "feedbackMode");
		expect(row?.summary).toMatch(
			/Hephaestus posts copies on the work for 2 of 3 Automatic practices\.$/u,
		);
	});

	it("says nothing about copies on the work when no practice is Automatic", () => {
		const row = workspaceSetupRows({
			...ready,
			feedbackMode: {
				status: "known",
				onRequest: 3,
				automatic: 0,
				automaticWorkCopyOff: 0,
				off: 0,
				defaultMode: "ON_REQUEST",
				defaultModeChosen: true,
				defaultWorkCopyEnabled: true,
			},
		}).find((candidate) => candidate.id === "feedbackMode");
		expect(row?.status).toBe("done");
		expect(row?.summary).not.toMatch(/Copies on the work/u);
	});

	it("leaves the step incomplete while no default mode is chosen", () => {
		const row = workspaceSetupRows({
			...ready,
			feedbackMode: {
				status: "known",
				onRequest: 0,
				automatic: 0,
				automaticWorkCopyOff: 0,
				off: 0,
				defaultMode: "AUTOMATIC",
				defaultModeChosen: false,
				defaultWorkCopyEnabled: false,
			},
		}).find((candidate) => candidate.id === "feedbackMode");
		expect(row?.status).toBe("incomplete");
		expect(row?.summary).toMatch(/Hephaestus posts nothing on the work\.$/u);
	});

	it("counts Automatic with and without the work copy as one mode", () => {
		const row = workspaceSetupRows({
			...ready,
			feedbackMode: {
				status: "known",
				onRequest: 0,
				automatic: 2,
				automaticWorkCopyOff: 1,
				off: 1,
				defaultMode: "AUTOMATIC",
				defaultModeChosen: true,
				defaultWorkCopyEnabled: true,
			},
		}).find((candidate) => candidate.id === "feedbackMode");
		expect(row?.summary).toBe(
			"Automatic for 3 practices and off for 1 practice. Hephaestus posts copies on the work for 2 of 3 Automatic practices.",
		);
	});

	it("marks feedback off for every practice as done, since an admin chose it", () => {
		const row = workspaceSetupRows({
			...ready,
			feedbackMode: {
				status: "known",
				onRequest: 0,
				automatic: 0,
				automaticWorkCopyOff: 0,
				off: 3,
				defaultMode: "OFF",
				defaultModeChosen: true,
				defaultWorkCopyEnabled: true,
			},
		}).find((candidate) => candidate.id === "feedbackMode");
		expect(row?.status).toBe("done");
	});
});

const job = (status: SyncJob["status"]): SyncJob => ({
	id: 1,
	status,
	type: "INITIAL",
	trigger: "LIFECYCLE",
	cancelRequested: false,
	createdAt: new Date("2026-10-01T00:00:00Z"),
});
const sync = (overrides: Partial<ConnectionSyncStatus>): ConnectionSyncStatus => ({
	connectionId: 3,
	reference: source.reference,
	kind: "GITHUB",
	connectionState: "ACTIVE",
	health: "HEALTHY",
	backfillSupported: true,
	freshness: "NEVER",
	resourceCounts: { total: 4, pending: 0, errored: 0, stale: 0 },
	...overrides,
});
const synced = new Date("2026-10-01T00:00:00Z");

describe("the repositories fact from the server's sync status", () => {
	it("says synced only when every repository has synced and none fails", () => {
		expect(syncFact(sync({ lastSuccessfulSyncAt: synced }))).toStrictEqual({
			status: "synced",
			total: 4,
		});
		// A reconciliation running over synced repositories does not reopen the row.
		expect(
			syncFact(sync({ lastSuccessfulSyncAt: synced, activeJob: job("RUNNING") })),
		).toStrictEqual({ status: "synced", total: 4 });
	});

	it("says waiting for a queued job, and for a connection that never synced", () => {
		const neverSynced = { total: 4, pending: 4, errored: 0, stale: 0 };
		expect(
			syncFact(sync({ resourceCounts: neverSynced, activeJob: job("PENDING") })),
		).toStrictEqual({ status: "waiting" });
		expect(syncFact(sync({ resourceCounts: neverSynced }))).toStrictEqual({
			status: "waiting",
		});
		// No repository discovered before the first sync is not "none added".
		expect(
			syncFact(sync({ resourceCounts: { total: 0, pending: 0, errored: 0, stale: 0 } })),
		).toStrictEqual({ status: "waiting" });
	});

	it("says syncing only while a job runs, with the backfill percent the server gives", () => {
		expect(
			syncFact(
				sync({
					resourceCounts: { total: 4, pending: 3, errored: 0, stale: 0 },
					activeJob: job("RUNNING"),
					backfill: { state: "RUNNING", percent: 40 },
				}),
			),
		).toStrictEqual({ status: "syncing", percent: 40 });
	});

	it("says empty only once a finished sync found no repository", () => {
		expect(
			syncFact(
				sync({
					lastSuccessfulSyncAt: synced,
					resourceCounts: { total: 0, pending: 0, errored: 0, stale: 0 },
				}),
			),
		).toStrictEqual({ status: "empty" });
	});

	it.each([
		["a repository added after the last sync", { total: 4, pending: 1, errored: 0, stale: 0 }],
		[
			"a repository whose sync failed, after a job with warnings",
			{ total: 4, pending: 0, errored: 1, stale: 1 },
		],
	])("cannot establish completion with %s", (_, resourceCounts) => {
		expect(
			syncFact(
				sync({
					lastSuccessfulSyncAt: synced,
					lastJob: job("SUCCEEDED_WITH_WARNINGS"),
					resourceCounts,
				}),
			),
		).toStrictEqual({ status: "unknown" });
	});

	it("keeps the repository status unknown without a sync read", () => {
		expect(syncFact(undefined)).toStrictEqual({ status: "unknown" });
	});
});

it("shows ready channels and collections without asking for a repository", () => {
	const rows = workspaceSetupRows({
		...ready,
		sources: ["SLACK", "OUTLINE"].map((provider) => ({
			reference: exampleReference({ provider, kind: "tool", id: provider, title: provider }),
			active: true,
			usable: true,
			selected: true,
			ready: true,
			failed: false,
		})),
	});
	expect(rows.filter((row) => row.status === "done").map((row) => row.title)).toStrictEqual(
		expect.arrayContaining(["channels", "collections"]),
	);
	expect(rows.some((row) => row.title === "repositories")).toBe(false);
});

it("keeps progress on its own connection and never selects a server by order", () => {
	const second = {
		...source,
		reference: exampleReference({
			provider: "GITLAB",
			kind: "tool",
			id: "8",
			sourceKey: "8",
			host: "git.example.org",
			title: "GitLab",
		}),
	};
	const catalog = [source, second].map(
		({ reference }) =>
			({
				reference,
				connectionId: Number(reference.id),
				connectionState: "ACTIVE",
				credentialsStored: true,
				displayName: reference.origin.name,
				severalConnections: true,
				kind: reference.origin.provider,
				managedAtProvider: false,
				nextAction: "SYNC",
			}) satisfies IntegrationCatalogEntry,
	);
	expect(progressConnection([source, second], catalog)).toBeUndefined();
	expect(progressConnection([second], catalog)).toBe(8);
	const sources = setupSources([second, source], catalog, sync({}));
	expect(sources?.map((each) => each.progress)).toStrictEqual([
		undefined,
		{ status: "synced", total: 4 },
	]);
	expect(
		setupSources([source], catalog, sync({ reference: second.reference }))?.[0]?.progress,
	).toBeUndefined();
	expect(
		setupSources([source], catalog, sync({ reference: { availability: "UNAVAILABLE" } }))?.[0]
			?.progress,
	).toBeUndefined();
});
