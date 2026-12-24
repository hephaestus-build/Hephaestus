// @vitest-environment jsdom
import { notifyManager, QueryClientProvider } from "@tanstack/react-query";
import { act, createElement } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, expect, it, vi } from "vitest";

import {
	NO_FEEDBACK,
	NOT_MET_ROW,
	OWN_PAGE,
	OWN_TRACE,
	READY_ON_GITHUB,
	WORK_FEEDBACK,
} from "~/components/report/fixtures";
import { refreshInterval, SETTLING_REFRESH_MS, VISIBLE_REFRESH_MS } from "~/shared/review-context";
import type { RpcRequest, RpcResult } from "~/shared/rpc";
import { required } from "~/testing/required";
import { createQueryClient } from "~/ui/worker-state";
import { InlineView } from "~/views/InlineView";

/** What the worker answers each command with; a test swaps one to make a refresh fail. */
const answers = new Map<RpcRequest["type"], () => RpcResult<unknown>>();
/** Every request the frame sent, in order. */
const sent: RpcRequest[] = [];

function ok(data: unknown): () => RpcResult<unknown> {
	return () => ({ ok: true, data, generation: 3 });
}

vi.mock("@wxt-dev/browser", () => ({
	browser: {
		runtime: {
			id: "test-extension",
			getURL: (path: string) => `chrome-extension://test-extension${path}`,
			onMessage: { addListener: () => undefined },
			sendMessage: async (request: RpcRequest) => {
				sent.push(request);
				return answers.get(request.type)?.();
			},
		},
	},
}));

/** Layout and visibility are not what this test is about; the observers report nothing. */
function inertObserver() {
	return { observe: () => undefined, disconnect: () => undefined };
}

let container: HTMLDivElement;
let root: Root;
let client: ReturnType<typeof createQueryClient>;

beforeEach(() => {
	notifyManager.setNotifyFunction((notify) => act(notify));
	vi.stubGlobal("IS_REACT_ACT_ENVIRONMENT", true);
	vi.stubGlobal("ResizeObserver", vi.fn(inertObserver));
	vi.stubGlobal("IntersectionObserver", vi.fn(inertObserver));
	vi.stubGlobal("location", { ancestorOrigins: [], search: "" });
	answers.clear();
	sent.length = 0;
	answers.set(
		"get-state",
		ok({ generation: 3, developmentBuild: false, session: { status: "signed-out" } }),
	);
	answers.set("get-report-view", ok({ expanded: true }));
	answers.set("get-context", ok(READY_ON_GITHUB));
	answers.set("get-work-feedback", ok(WORK_FEEDBACK));
	container = document.createElement("div");
	document.body.append(container);
	root = createRoot(container);
	client = createQueryClient();
});

afterEach(async () => {
	await act(async () => root.unmount());
	await client.cancelQueries();
	client.clear();
	notifyManager.setNotifyFunction((notify) => notify());
	container.remove();
	vi.useRealTimers();
	vi.unstubAllGlobals();
});

it.each([
	{ status: "QUEUED", text: "Review waiting", interval: SETTLING_REFRESH_MS },
	{ status: "RUNNING", text: "Review running", interval: SETTLING_REFRESH_MS },
	{ status: "FAILED", text: "review failed", interval: VISIBLE_REFRESH_MS },
	{ status: "CANCELLED", text: "review cancelled", interval: VISIBLE_REFRESH_MS },
] as const)(
	"shows a $status request on first load without observations",
	async ({ status, text, interval }) => {
		const trace = required(READY_ON_GITHUB.trace);
		const context = {
			...READY_ON_GITHUB,
			trace: {
				...trace,
				review: { ...trace.review, origin: "REQUEST" as const, status, completedAt: undefined },
				events: [],
				results: [],
			},
		};
		answers.set("get-context", ok(context));
		answers.set("get-work-feedback", ok(NO_FEEDBACK));
		answers.set("list-results", ok({ ...OWN_PAGE, rows: [], total: 0 }));
		await act(async () => {
			root.render(createElement(QueryClientProvider, { client }, createElement(InlineView)));
		});
		await vi.waitFor(() => {
			const line = container.querySelector("button[aria-expanded=true]")?.textContent;
			expect(line).toContain(text);
			expect(line).toContain("No recorded comments for you");
			expect(line).not.toContain("status unavailable");
		});
		expect(refreshInterval(context)).toBe(interval);
	},
);

it.each([
	{
		status: "COMPLETE_WITH_NOTES",
		completedAt: OWN_TRACE.review.completedAt,
		line: /3 comments for you · review status unavailable/u,
		footer: /Review status unavailable\./u,
		interval: VISIBLE_REFRESH_MS,
	},
	{
		status: "QUEUED",
		completedAt: undefined,
		line: /Review waiting · 3 comments for you/u,
		footer: /The review has not started yet\./u,
		interval: SETTLING_REFRESH_MS,
	},
	{
		status: "COMPLETE",
		completedAt: OWN_TRACE.review.completedAt,
		line: /3 comments for you · reviewed .+ ago/u,
		footer: /Reviewed .+ at 4f2a9c1\./u,
		interval: VISIBLE_REFRESH_MS,
	},
])("shows the review status and keeps comments readable for $status", async (testCase) => {
	const trace = required(READY_ON_GITHUB.trace);
	const context = {
		...READY_ON_GITHUB,
		trace: {
			...trace,
			review: {
				...trace.review,
				status: testCase.status,
				completedAt: testCase.completedAt,
				reviewLabel: "Practice review",
			},
		},
	};
	answers.set("get-context", ok(context));
	answers.set("list-results", ok(OWN_PAGE));
	await act(async () => {
		root.render(createElement(QueryClientProvider, { client }, createElement(InlineView)));
	});
	await vi.waitFor(() =>
		expect(container.querySelector("a[href$='#issuecomment-2211']")?.textContent).toBe(
			"Summary comment",
		),
	);
	expect(container.querySelector("button[aria-expanded=true]")?.textContent).toMatch(testCase.line);
	expect(container.textContent).toMatch(testCase.footer);
	expect(refreshInterval(context)).toBe(testCase.interval);
});

it("says a failed feedback refresh failed, rather than keep old comments under a fresh context", async () => {
	await act(async () => {
		root.render(createElement(QueryClientProvider, { client }, createElement(InlineView)));
	});
	await vi.waitFor(() => expect(container.textContent).toContain("Descriptive merge request"));

	answers.set("get-work-feedback", () => ({
		ok: false,
		error: { code: "server", message: "Hephaestus ran into a problem." },
		generation: 3,
	}));
	await act(async () => {
		await client.refetchQueries();
	});
	await vi.waitFor(() => expect(container.textContent).toContain("Hephaestus ran into a problem."));
	// The context refreshed fine; the feedback did not, and none of the old comments remain.
	expect(container.textContent).toContain("We could not load your comments");
	expect(container.textContent).not.toContain("Descriptive merge request");
	expect(container.querySelector("[role=alert]")).not.toBeNull();
});

it("asks for the reader's results only once the report is open", async () => {
	answers.set("get-report-view", ok({ expanded: false }));
	answers.set("list-results", ok(OWN_PAGE));
	await act(async () => {
		root.render(createElement(QueryClientProvider, { client }, createElement(InlineView)));
	});
	await vi.waitFor(() =>
		expect(sent.some((request) => request.type === "get-work-feedback")).toBe(true),
	);
	expect(sent.some((request) => request.type === "list-results")).toBe(false);
	const toggle = container.querySelector<HTMLButtonElement>("button[aria-expanded=false]");
	await act(async () => {
		toggle?.click();
	});
	await vi.waitFor(() => expect(container.textContent).toContain(NOT_MET_ROW.summary));
	expect(sent.filter((request) => request.type === "list-results")).toHaveLength(1);
});

it("refreshes new and repaired results while the report stays open", async () => {
	vi.useFakeTimers();
	answers.set("list-results", ok({ ...OWN_PAGE, rows: [], total: 0 }));
	answers.set("get-work-feedback", ok({ ...WORK_FEEDBACK, comments: [] }));
	await act(async () => {
		root.render(createElement(QueryClientProvider, { client }, createElement(InlineView)));
		await vi.advanceTimersByTimeAsync(100);
	});
	await act(async () => {
		await vi.advanceTimersByTimeAsync(100);
	});
	expect(container.textContent).toContain("No observations about your work here.");
	expect(container.textContent).not.toContain(NOT_MET_ROW.summary);

	answers.set("list-results", ok(OWN_PAGE));
	await act(async () => {
		await vi.advanceTimersByTimeAsync(VISIBLE_REFRESH_MS);
	});
	expect(container.textContent).toContain(NOT_MET_ROW.summary);

	const repairedSummary = "The repaired description explains the purpose of the change.";
	answers.set(
		"list-results",
		ok({
			...OWN_PAGE,
			rows: [{ ...NOT_MET_ROW, outcome: "MET", summary: repairedSummary }],
			total: 1,
		}),
	);
	await act(async () => {
		await vi.advanceTimersByTimeAsync(VISIBLE_REFRESH_MS);
	});
	expect(container.textContent).toContain(repairedSummary);
	expect(container.textContent).not.toContain(NOT_MET_ROW.summary);
	expect(container.querySelector("button[aria-expanded=true]")).not.toBeNull();
});
