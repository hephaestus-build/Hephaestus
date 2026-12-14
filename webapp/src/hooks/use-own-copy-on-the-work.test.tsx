import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";

import { getFeedbackCardQueryKey } from "@/api/@tanstack/react-query.gen";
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
		// A later confirmation, once the first has ended, is a new command.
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

	it("ends sending with the confirmation, and offers nothing until the card is read again", async () => {
		const wire = serve();
		const client = newClient();
		const { result } = mount(client);
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		const gate = deferred();
		wire.cardGates.set("feedback-1", gate.promise);

		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});

		// The card read is held, and sending has ended: no command is offered from the old read.
		await waitFor(() => expect(wire.posts).toHaveLength(1));
		await waitFor(() => expect(result.current?.sending).toBe(false));
		expect(result.current?.state).toMatchObject({ copy: { allowedCommands: [] } });
		gate.resolve();
		await waitFor(() =>
			expect(result.current?.state).toMatchObject({ copy: { allowedCommands: ["WITHDRAW"] } }),
		);
	});

	it("reads the card from nothing when a confirmation is answered with the uniform 404", async () => {
		const wire = serve();
		wire.post = notFound;
		const { result } = mount(newClient());
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		const gate = deferred();
		wire.cardGates.set("feedback-1", gate.promise);

		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});

		// No copy from before the answer is shown while the card is read.
		await waitFor(() => expect(result.current?.state.status).toBe("loading"));
		expect(result.current?.outcome).toBeUndefined();
		gate.resolve();
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
	});

	it("reads the card from nothing when the command's own read is the uniform 404", async () => {
		const wire = serve();
		const gate = deferred();
		wire.commandAnswer = () => {
			wire.cardGates.set("feedback-1", gate.promise);
			return notFound();
		};
		const { result } = mount(newClient());
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));

		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});

		await waitFor(() => expect(result.current?.state.status).toBe("loading"));
		gate.resolve();
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		// The answer is kept: nothing reads the command again, and so nothing resets the card again.
		expect(wire.commandReads).toBe(1);
	});

	it("drops a refusal once a card read names another revision", async () => {
		const wire = serve();
		wire.commandAnswer = () =>
			HttpResponse.json(
				command("REFUSED", { settledAt: "2026-12-01T12:00:01Z", reason: "attempt-limit" }),
			);
		const client = newClient();
		const { result } = mount(client);
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});
		await waitFor(() => expect(result.current?.outcome?.kind).toBe("refused"));

		// The card read that follows a change from somewhere else wins over what was read before.
		wire.cards.set("feedback-1", withdrawn);
		await act(async () => {
			await client.invalidateQueries({
				queryKey: getFeedbackCardQueryKey({
					path: { workspaceSlug: "acme", feedbackId: "feedback-1" },
				}),
			});
		});

		await waitFor(() => expect(result.current?.outcome).toBeUndefined());
		expect(wire.commandReads).toBe(1);
	});

	it("reads the card again while it lists a command in an unknown state, and stops when it does not", async () => {
		vi.useFakeTimers({
			toFake: ["setTimeout", "setInterval", "clearTimeout", "clearInterval", "Date"],
		});
		const wire = serve();
		wire.cards.set("feedback-1", {
			...posted,
			allowedCommands: [],
			pendingCommand: command("CANCELLED"),
		});
		const { result } = mount(newClient());
		await act(async () => {
			await vi.advanceTimersByTimeAsync(100);
		});
		expect(result.current?.commandUnknown).toBe(true);
		const first = wire.cardReads.length;

		await act(async () => {
			await vi.advanceTimersByTimeAsync(10_000);
		});
		expect(wire.cardReads.length).toBeGreaterThan(first + 2);

		// The card stops listing it: the next read is the last.
		wire.cards.set("feedback-1", withdrawn);
		await act(async () => {
			await vi.advanceTimersByTimeAsync(4000);
		});
		expect(result.current?.commandUnknown).toBe(false);
		const reads = wire.cardReads.length;
		await act(async () => {
			await vi.advanceTimersByTimeAsync(60_000);
		});

		expect(wire.cardReads).toHaveLength(reads);
		// Nothing of this reader's own is read for a command that another tab sent.
		expect(wire.commandReads).toBe(0);
	});
});
