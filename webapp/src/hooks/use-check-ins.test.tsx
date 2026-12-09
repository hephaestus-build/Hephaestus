import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, renderHook } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import type { ReactNode } from "react";
import { afterEach, describe, expect, it } from "vitest";

import type { CheckIn } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { listCheckInsQueryKey } from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import type { Wire } from "@/lib/dates";
import { server } from "@/mocks/server";
import { useCreateCheckIn } from "./use-check-ins";

const CREATED = {
	id: "8f0c2b52-3a4e-4d0e-9a0b-1c2d3e4f5a60",
	state: "ACTIVE",
	aboutGoal: false,
	weekday: "MONDAY",
	localTime: "09:00",
	timeZone: "Europe/Berlin",
	nextOccurrenceAt: "2026-12-07T08:00:00Z",
	revision: 0,
} satisfies Wire<CheckIn>;

const DRAFT = {
	aboutGoal: false,
	weekday: "MONDAY",
	localTime: "09:00",
	timeZone: "Europe/Berlin",
} as const;

function setup() {
	const client = new QueryClient({
		defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
	});
	server.use(http.post("*/user/check-ins", () => HttpResponse.json(CREATED, { status: 201 })));
	const { result } = renderHook(() => useCreateCheckIn(), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
	return { client, result };
}

afterEach(cleanup);

describe("useCreateCheckIn", () => {
	it("puts a new check-in at the head of a list that was read", async () => {
		const { client, result } = setup();
		client.setQueryData(listCheckInsQueryKey(), [{ ...CREATED, id: "older" }]);
		await act(async () => result.current.create(DRAFT));
		expect(
			client.getQueryData<CheckIn[]>(listCheckInsQueryKey())?.map(({ id }) => id),
		).toStrictEqual([CREATED.id, "older"]);
	});

	it("leaves a list that was never read unread, so its first read is whole", async () => {
		const { client, result } = setup();
		await act(async () => result.current.create(DRAFT));
		expect(client.getQueryData(listCheckInsQueryKey())).toBeUndefined();
	});
});
