import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";

import { getCardCommandQueryKey } from "@/api/@tanstack/react-query.gen";
import { useOwnCopyOnTheWork } from "@/hooks/use-own-copy-on-the-work";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";

const OPERATION_ID = "00000000-0000-4000-8000-0000000000aa";
const WITHDRAW_BODY = { command: "WITHDRAW" } as const;

const posted = {
	copyState: "POSTED",
	revision: "rev-1",
	allowedCommands: ["WITHDRAW"],
	item: { id: "pr-42", kind: "PULL_REQUEST", label: "#42" },
	postedAt: "2026-12-01T10:00:00Z",
	copies: [],
	problems: [],
};

const withdrawn = {
	copyState: "WITHDRAWN",
	revision: "rev-2",
	allowedCommands: [],
	item: { id: "pr-42", kind: "PULL_REQUEST", label: "#42" },
	withdrawnAt: "2026-12-01T11:00:00Z",
	withdrawnBy: "PERSON",
};

const command = (state: string, extra: Record<string, unknown> = {}) => ({
	state,
	operationId: OPERATION_ID,
	command: "WITHDRAW",
	confirmedAt: "2026-12-01T12:00:00Z",
	...extra,
});

const notFound = () => HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });
const unavailable = () => HttpResponse.json({ status: 503, title: "Unavailable" }, { status: 503 });

/** What the wire answers, changed by a test as it goes. */
interface Wire {
	cards: Map<string, Record<string, unknown>>;
	cardGates: Map<string, Promise<void>>;
	cardReads: string[];
	cardAnswer?: () => Response;
	posts: unknown[];
	post: () => Response | Promise<Response>;
	commandReads: number;
	commandAnswer: () => Response;
}

function serve(feedbackIds: string[] = ["feedback-1"]): Wire {
	const wire: Wire = {
		cards: new Map(feedbackIds.map((id) => [id, posted])),
		cardGates: new Map(),
		cardReads: [],
		posts: [],
		post: () => HttpResponse.json(command("PENDING"), { status: 202 }),
		commandReads: 0,
		commandAnswer: () => HttpResponse.json(command("DONE", { settledAt: "2026-12-01T12:00:01Z" })),
	};
	server.use(
		http.get(
			"*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/card",
			async ({ params }) => {
				const id = String(params.feedbackId);
				wire.cardReads.push(id);
				await wire.cardGates.get(id);
				return wire.cardAnswer?.() ?? HttpResponse.json(wire.cards.get(id));
			},
		),
		http.post(
			"*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/card/commands",
			async ({ request }) => {
				wire.posts.push(await request.json());
				return wire.post();
			},
		),
		http.get(
			"*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/card/commands/:operationId",
			() => {
				wire.commandReads += 1;
				return wire.commandAnswer();
			},
		),
	);
	return wire;
}

function newClient() {
	return new QueryClient({
		defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
	});
}

function mount(client: QueryClient, feedbackId = "feedback-1") {
	return renderHook(() => useOwnCopyOnTheWork("acme", feedbackId), {
		wrapper: ({ children }: { children: ReactNode }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
}

afterEach(() => {
	vi.useRealTimers();
});

describe("useOwnCopyOnTheWork", () => {
	it("sends one confirmation for two activations before the first has rendered", async () => {
		const wire = serve();
		const { result } = mount(newClient());
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));

		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});

		await waitFor(() => expect(wire.posts).toHaveLength(1));
		// A later confirmation, once the first has settled, is a new command.
		await waitFor(() => expect(result.current?.sending).toBe(false));
		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});
		await waitFor(() => expect(wire.posts).toHaveLength(2));
	});

	it("sends one confirmation across two views of a card, one of which is gone", async () => {
		const wire = serve();
		const answer = deferred();
		wire.post = async () => {
			await answer.promise;
			return HttpResponse.json(command("PENDING"), { status: 202 });
		};
		const client = newClient();
		const first = mount(client);
		await waitFor(() => expect(first.result.current?.state.status).toBe("ready"));
		const second = mount(client);
		await waitFor(() => expect(second.result.current?.state.status).toBe("ready"));

		act(() => {
			first.result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});
		await waitFor(() => expect(wire.posts).toHaveLength(1));
		first.unmount();
		// The other view saw nothing of the confirmation, and shows that one is on its way.
		await waitFor(() => expect(second.result.current?.sending).toBe(true));
		act(() => {
			second.result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});
		answer.resolve();
		await waitFor(() => expect(second.result.current?.sending).toBe(false));

		expect(wire.posts).toHaveLength(1);
	});

	it("keeps the copy hidden after a 404 for a view that mounts before the card is read again", async () => {
		const wire = serve();
		wire.post = notFound;
		const client = newClient();
		const first = mount(client);
		await waitFor(() => expect(first.result.current?.state.status).toBe("ready"));
		const gate = deferred();
		wire.cardGates.set("feedback-1", gate.promise);

		act(() => {
			first.result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});
		await waitFor(() => expect(first.result.current).toBeUndefined());
		first.unmount();
		const again = mount(client);

		// The cached card is from before the answer. It must not show while the new read is on its way.
		await waitFor(() => expect(wire.cardReads.length).toBeGreaterThan(2));
		expect(again.result.current).toBeUndefined();
		gate.resolve();
		await waitFor(() => expect(again.result.current?.state.status).toBe("ready"));
	});

	it("keeps the copy hidden when the card cannot be read again, and a later confirmation is refused", async () => {
		const wire = serve();
		wire.post = notFound;
		const client = newClient();
		const { result } = mount(client);
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		const stale = result.current?.onConfirm;
		wire.cardAnswer = unavailable;

		act(() => {
			stale?.(WITHDRAW_BODY, "rev-1");
		});
		await waitFor(() => expect(wire.posts).toHaveLength(1));
		await waitFor(() => expect(client.isMutating()).toBe(0));
		expect(result.current).toBeUndefined();

		// A press from the copy that was on the screen: another refusal. Only a card read that
		// succeeds says the reader still has the copy.
		wire.post = unavailable;
		act(() => {
			stale?.(WITHDRAW_BODY, "rev-1");
		});
		await waitFor(() => expect(wire.posts).toHaveLength(2));
		await waitFor(() => expect(client.isMutating()).toBe(0));
		expect(result.current).toBeUndefined();
	});

	it("leaves the sending state when this card is read again, whatever another card's read does", async () => {
		const wire = serve(["feedback-1", "feedback-2"]);
		const client = newClient();
		const first = mount(client, "feedback-1");
		const second = mount(client, "feedback-2");
		await waitFor(() => expect(first.result.current?.state.status).toBe("ready"));
		await waitFor(() => expect(second.result.current?.state.status).toBe("ready"));
		const hold = deferred();
		const own = deferred();
		wire.cardGates.set("feedback-2", hold.promise);
		wire.cardGates.set("feedback-1", own.promise);
		wire.cards.set("feedback-1", withdrawn);

		act(() => {
			first.result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});

		await waitFor(() => expect(first.result.current?.sending).toBe(true));
		own.resolve();
		await waitFor(() => expect(first.result.current?.sending).toBe(false));
		expect(wire.cardReads.filter((id) => id === "feedback-2").length).toBeGreaterThan(1);
		hold.resolve();
	});

	it("reads the card again when a settled command is gone, and shows what that read says", async () => {
		const wire = serve();
		wire.commandAnswer = () =>
			HttpResponse.json(
				command("REFUSED", { settledAt: "2026-12-01T12:00:01Z", reason: "deadline" }),
			);
		const client = newClient();
		const { result } = mount(client);
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});
		await waitFor(() => expect(result.current?.outcome?.kind).toBe("refused"));
		await waitFor(() => expect(client.isMutating()).toBe(0));
		const reads = wire.cardReads.length;
		await waitFor(() => expect(client.isFetching()).toBe(0));

		// The command is read once more, after the refresh, and is no longer there.
		wire.commandAnswer = notFound;
		wire.cards.set("feedback-1", withdrawn);
		await act(async () => {
			await client.invalidateQueries({
				queryKey: getCardCommandQueryKey({
					path: { workspaceSlug: "acme", feedbackId: "feedback-1", operationId: OPERATION_ID },
				}),
			});
		});

		// The card read that follows decides: the refusal that the cached read held is not shown.
		await waitFor(() => expect(wire.cardReads.length).toBeGreaterThan(reads));
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		expect(result.current?.outcome).toBeUndefined();
	});

	it("stops reading a command in a state it does not know once the card no longer lists it", async () => {
		vi.useFakeTimers({
			toFake: ["setTimeout", "setInterval", "clearTimeout", "clearInterval", "Date"],
		});
		const wire = serve();
		wire.post = () => {
			wire.cards.set("feedback-1", {
				...posted,
				allowedCommands: [],
				pendingCommand: command("PENDING"),
			});
			return HttpResponse.json(command("PENDING"), { status: 202 });
		};
		wire.commandAnswer = () => HttpResponse.json(command("CANCELLED"));
		const client = newClient();
		const { result } = mount(client);
		await act(async () => {
			await vi.advanceTimersByTimeAsync(100);
		});
		expect(result.current?.state.status).toBe("ready");
		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});
		// The card lists the command as open, so the unknown state is not an end.
		await act(async () => {
			await vi.advanceTimersByTimeAsync(20_000);
		});
		expect(wire.commandReads).toBeGreaterThan(2);

		wire.cards.set("feedback-1", withdrawn);
		await act(async () => {
			await vi.advanceTimersByTimeAsync(30_000);
		});
		const reads = wire.commandReads;
		await act(async () => {
			await vi.advanceTimersByTimeAsync(60_000);
		});

		expect(wire.commandReads).toBe(reads);
	});
});
