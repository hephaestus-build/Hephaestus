import { QueryClient, QueryClientProvider, useQuery } from "@tanstack/react-query";
import { act, cleanup, renderHook, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
	getRestoreNoticeQueryKey,
	getMentorProfileQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { RestoreNotice } from "@/api/types.gen";
import { noteRestore } from "@/areas/accounts/lib/restore-notice";
import type { Wire } from "@/lib/dates";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { useRestoreNotice } from "./use-restore-notice";

const FIRST = "2026-12-01T10:00:00Z";
const SECOND = "2026-12-08T10:00:00Z";
const POINT = "2026-12-07T23:00:00Z";

const notice = (restoredAt: string, dismissed: boolean) =>
	({ restoredAt, restorePoint: POINT, dismissed }) satisfies Wire<RestoreNotice>;

/** A second client: it holds a cached read from before the restore. */
function setup(onNewRestore?: () => void) {
	const client = new QueryClient({
		defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
	});
	client.setQueryData(getMentorProfileQueryKey(), {
		words: "from-before-the-restore",
		revision: 1,
	});
	const { result } = renderHook(() => useRestoreNotice(onNewRestore), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
	return { client, result };
}

beforeEach(() => sessionStorage.clear());
afterEach(cleanup);

describe("useRestoreNotice", () => {
	// #4968 case 50
	it("drops every cached read when this tab first sees a newer restore, also after a dismissal elsewhere", async () => {
		noteRestore(new Date(FIRST));
		server.use(http.get("*/user/restore-notice", () => HttpResponse.json(notice(SECOND, true))));

		const { client, result } = setup();

		await waitFor(() => expect(client.getQueryData(getMentorProfileQueryKey())).toBeUndefined());
		expect(result.current.banner.status).toBe("empty");
	});

	it("keeps a read on screen while it loads again after a newer restore, so nothing flashes empty", async () => {
		noteRestore(new Date(FIRST));
		server.use(http.get("*/user/restore-notice", () => HttpResponse.json(notice(SECOND, true))));
		const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		let loads = 0;
		const seenData: (string | undefined)[] = [];
		const { result } = renderHook(
			() => {
				useRestoreNotice();
				const identity = useQuery({
					queryKey: getMentorProfileQueryKey(),
					queryFn: async () => {
						loads += 1;
						return "Ada";
					},
				});
				seenData.push(identity.data);
				return identity;
			},
			{
				wrapper: ({ children }: { children: ReactNode }) => (
					<QueryClientProvider client={client}>{children}</QueryClientProvider>
				),
			},
		);

		await waitFor(() => expect(loads).toBe(2));
		expect(result.current.data).toBe("Ada");
		const firstLoaded = seenData.indexOf("Ada");
		expect(seenData.slice(firstLoaded)).not.toContain(undefined);
	});

	it("keeps the cache while the restore is the one this tab saw", async () => {
		noteRestore(new Date(SECOND));
		server.use(http.get("*/user/restore-notice", () => HttpResponse.json(notice(SECOND, false))));

		const { client, result } = setup();

		await waitFor(() => expect(result.current.banner.status).toBe("shown"));
		expect(client.getQueryData(getMentorProfileQueryKey())).toBeDefined();
	});

	it("keeps the cache on the first read of a tab", async () => {
		server.use(http.get("*/user/restore-notice", () => HttpResponse.json(notice(SECOND, false))));

		const { client, result } = setup();

		await waitFor(() => expect(result.current.banner.status).toBe("shown"));
		expect(client.getQueryData(getMentorProfileQueryKey())).toBeDefined();
	});

	it("shows no banner and keeps the cache when the instance was never restored", async () => {
		noteRestore(undefined);
		server.use(http.get("*/user/restore-notice", () => new HttpResponse(null, { status: 204 })));

		const { client, result } = setup();

		await waitFor(() => expect(result.current.banner.status).toBe("empty"));
		expect(client.getQueryData(getMentorProfileQueryKey())).toBeDefined();
	});

	it("sends the restoredAt that it saw when the person dismisses, and then shows nothing", async () => {
		noteRestore(new Date(SECOND));
		let sent: unknown;
		server.use(
			http.get("*/user/restore-notice", () => HttpResponse.json(notice(SECOND, false))),
			http.put("*/user/restore-notice", async ({ request }) => {
				sent = await request.json();
				return HttpResponse.json(notice(SECOND, true));
			}),
		);
		const { result } = setup();
		await waitFor(() => expect(result.current.banner.status).toBe("shown"));

		act(() => result.current.onDismiss());

		await waitFor(() => expect(result.current.banner.status).toBe("empty"));
		expect(sent).toStrictEqual({ restoredAt: new Date(SECOND).toISOString() });
	});

	it("keeps the dismissal when a read that started before it answers after it", async () => {
		noteRestore(new Date(SECOND));
		server.use(http.get("*/user/restore-notice", () => HttpResponse.json(notice(SECOND, false))));
		const { client, result } = setup();
		await waitFor(() => expect(result.current.banner.status).toBe("shown"));
		const lateRead = deferred();
		server.use(
			http.get("*/user/restore-notice", async () => {
				await lateRead.promise;
				return HttpResponse.json(notice(SECOND, false));
			}),
			http.put("*/user/restore-notice", () => HttpResponse.json(notice(SECOND, true))),
		);

		void client.refetchQueries({ queryKey: getRestoreNoticeQueryKey() });
		act(() => result.current.onDismiss());
		await waitFor(() => expect(result.current.banner.status).toBe("empty"));
		lateRead.resolve();

		await waitFor(() =>
			expect(client.isFetching({ queryKey: getRestoreNoticeQueryKey() })).toBe(0),
		);
		expect(client.getQueryData(getRestoreNoticeQueryKey())).toMatchObject({ dismissed: true });
		expect(result.current.banner.status).toBe("empty");
	});

	it("drops a first read that was in flight when the restore was seen, so its old result never shows", async () => {
		noteRestore(new Date(FIRST));
		server.use(http.get("*/user/restore-notice", () => HttpResponse.json(notice(SECOND, true))));
		const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
		const beforeTheRestore = deferred<string>();
		const read = vi
			.fn<() => Promise<string>>()
			.mockReturnValueOnce(beforeTheRestore.promise)
			.mockResolvedValueOnce("after the restore");
		const { result } = renderHook(
			() => {
				useRestoreNotice();
				return useQuery({ queryKey: getMentorProfileQueryKey(), queryFn: read });
			},
			{
				wrapper: ({ children }: { children: ReactNode }) => (
					<QueryClientProvider client={client}>{children}</QueryClientProvider>
				),
			},
		);

		await waitFor(() => expect(read).toHaveBeenCalledTimes(2));
		beforeTheRestore.resolve("before the restore");

		await waitFor(() =>
			expect(client.isFetching({ queryKey: getMentorProfileQueryKey() })).toBe(0),
		);
		expect(result.current.data).toBe("after the restore");
	});

	it("reloads what the router's loaders hold once, when this tab first sees a newer restore", async () => {
		noteRestore(new Date(FIRST));
		server.use(http.get("*/user/restore-notice", () => HttpResponse.json(notice(SECOND, true))));
		let reloads = 0;
		const { client } = setup(() => {
			reloads += 1;
		});

		await waitFor(() => expect(client.getQueryData(getMentorProfileQueryKey())).toBeUndefined());
		expect(reloads).toBe(1);
	});

	it("keeps the notice and says so when the dismissal fails", async () => {
		noteRestore(new Date(SECOND));
		server.use(
			http.get("*/user/restore-notice", () => HttpResponse.json(notice(SECOND, false))),
			http.put("*/user/restore-notice", () => new HttpResponse(null, { status: 500 })),
		);
		const { result } = setup();
		await waitFor(() => expect(result.current.banner.status).toBe("shown"));

		act(() => result.current.onDismiss());

		await waitFor(() => expect(result.current.banner.status).toBe("error"));
	});
});
