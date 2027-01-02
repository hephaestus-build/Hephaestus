import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";

import type { ActiveSync, ConnectionProgress } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";

import { type SetupSource, setupSources, sourceSetupRows, syncFact } from "./source-setup";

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
it.each<[string, SetupSource[] | undefined]>([
	["unknown", undefined],
	["to-do", []],
	["to-do", [{ ...source, ready: false, selected: false, progress: { status: "empty" } }]],
	["in-progress", [{ ...source, ready: false, progress: { status: "syncing", percent: 40 } }]],
	["in-progress", [{ ...source, ready: false, progress: { status: "waiting" } }]],
	["done", [{ ...source, progress: { status: "synced", total: 1 } }]],
])("says %s for the tools of a workspace", (status, sources) => {
	expect(sourceSetupRows(sources).map((row) => row.status)).toStrictEqual([status]);
});

const job = (status: ActiveSync["status"]): ActiveSync => ({
	id: 1,
	status,
	type: "RECONCILIATION",
});
const sync = (overrides: Partial<ConnectionProgress>): ConnectionProgress => ({
	included: { total: 4, pending: 0, errored: 0, stale: 0 },
	...overrides,
});
const synced = new Date("2026-10-01T00:00:00Z");

describe("the repositories fact from the progress of a connection", () => {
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
		expect(syncFact(sync({ included: neverSynced, activeJob: job("PENDING") }))).toStrictEqual({
			status: "waiting",
		});
		expect(syncFact(sync({ included: neverSynced }))).toStrictEqual({
			status: "waiting",
		});
		// No repository discovered before the first sync is not "none added".
		expect(
			syncFact(sync({ included: { total: 0, pending: 0, errored: 0, stale: 0 } })),
		).toStrictEqual({ status: "waiting" });
	});

	it("says syncing only while a job runs, with the share of items that the job has read", () => {
		expect(
			syncFact(
				sync({
					included: { total: 4, pending: 3, errored: 0, stale: 0 },
					activeJob: { ...job("RUNNING"), itemsProcessed: 2, itemsTotal: 5 },
				}),
			),
		).toStrictEqual({ status: "syncing", percent: 40 });
	});

	it("says empty only once a finished sync found no repository", () => {
		expect(
			syncFact(
				sync({
					lastSuccessfulSyncAt: synced,
					included: { total: 0, pending: 0, errored: 0, stale: 0 },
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
	])("cannot establish completion with %s", (_, included) => {
		expect(
			syncFact(
				sync({
					lastSuccessfulSyncAt: synced,
					included,
				}),
			),
		).toStrictEqual({ status: "unknown" });
	});

	it("keeps the repository status unknown without progress", () => {
		expect(syncFact(undefined)).toStrictEqual({ status: "unknown" });
	});
});

it("shows ready channels and collections without asking for a repository", () => {
	const rows = sourceSetupRows(
		[
			{ provider: "SLACK", title: "Slack" },
			{ provider: "OUTLINE", title: "Outline" },
		].map(({ provider, title }) => ({
			reference: exampleReference({ provider, kind: "tool", id: provider, title }),
			active: true,
			usable: true,
			selected: true,
			ready: true,
			failed: false,
		})),
	);
	expect(rows.map(({ status }) => status)).toStrictEqual(["done", "done"]);
	render(rows.map(({ source: key, title }) => <p key={key}>{title}</p>));
	expect(screen.getAllByRole("paragraph").map(({ textContent }) => textContent)).toStrictEqual([
		"Slack channels",
		"Outline collections",
	]);
});

it("gives each source the progress of its own connection", () => {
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
	const connections = [source, second].map(({ reference }, index) => ({
		reference,
		state: "ACTIVE" as const,
		progress: sync({ included: { total: index + 1, pending: 0, errored: 0, stale: 0 } }),
	}));
	expect(
		setupSources([second, source], [], connections)?.map((each) => each.progress),
	).toStrictEqual([
		{ status: "synced", total: 2 },
		{ status: "synced", total: 1 },
	]);
	expect(setupSources([source], [], connections.slice(1))?.[0]?.progress).toBeUndefined();
});
