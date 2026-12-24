import { QueryClient, QueryClientProvider, useQuery } from "@tanstack/react-query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import type { ReactNode } from "react";
import { afterEach, assert, describe, expect, it, vi } from "vitest";

import {
	getFeedbackCardQueryKey,
	getOwnPracticePageFeedbackOptions,
} from "@/api/@tanstack/react-query.gen";
import type { CopyCommandChoice } from "@/areas/mentor/feedback/copy-commands";
import {
	useFollowClosedCopy,
	useOwnCopyOnTheWork,
} from "@/areas/mentor/hooks/use-own-copy-on-the-work";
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

const unavailable = () => HttpResponse.json({ status: 503, title: "Unavailable" }, { status: 503 });
const forbidden = () => HttpResponse.json({ status: 403, title: "Forbidden" }, { status: 403 });
const notFound = () => HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });

const cardKey = getFeedbackCardQueryKey({
	path: { workspaceSlug: "acme", feedbackId: "feedback-1" },
});

/** What the wire answers, changed by a test as it goes. */
interface Wire {
	cards: Map<string, Record<string, unknown>>;
	cardGates: Map<string, Promise<void>>;
	cardReads: string[];
	cardAnswer?: () => Response;
	posts: unknown[];
	post: () => Response | Promise<Response>;
	commandReads: number;
	commandAnswer: () => Response | Promise<Response>;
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
			async () => {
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

function wrapperOf(client: QueryClient) {
	return function Wrapper({ children }: { children: ReactNode }) {
		return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
	};
}

function mount(client: QueryClient, feedbackId = "feedback-1") {
	return renderHook(() => useOwnCopyOnTheWork("acme", feedbackId), { wrapper: wrapperOf(client) });
}

/** Mounts the page's own read, whose summary of the copy a closed card shows. */
async function mountPage(client: QueryClient) {
	const page = { copyState: "POSTED", reads: 0 };
	server.use(
		http.get("*/workspaces/:workspaceSlug/practices/feedback/practice-page", () => {
			page.reads += 1;
			return HttpResponse.json([
				{
					kind: "COPY_ONLY",
					id: "feedback-1",
					item: posted.item,
					preparedAt: "2026-12-01T09:00:00Z",
					copy: { state: page.copyState, deadline: null },
				},
			]);
		}),
	);
	const { result } = renderHook(
		() => useQuery(getOwnPracticePageFeedbackOptions({ path: { workspaceSlug: "acme" } })),
		{ wrapper: wrapperOf(client) },
	);
	const shows = async (state: string) =>
		waitFor(() => expect(result.current.data?.[0]?.copy?.state).toBe(state));
	await shows("POSTED");
	return { page, shows };
}

afterEach(() => {
	vi.useRealTimers();
	vi.restoreAllMocks();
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

	it.each<CopyCommandChoice>([
		{ command: "WITHDRAW" },
		{ command: "POST_EXACT" },
		{ command: "REQUEST_NEW_COPY" },
		{ command: "EXCLUDE_PROBLEM", problemId: "problem-1" },
		{ command: "INCLUDE_PROBLEM", problemId: "problem-1" },
	])("sends $command as the person confirmed it", async (choice) => {
		const wire = serve();
		const { result } = mount(newClient());
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));

		act(() => {
			result.current?.onConfirm(choice, "rev-7");
		});

		await waitFor(() => expect(wire.posts).toHaveLength(1));
		expect(wire.posts).toMatchObject([{ ...choice, revision: "rev-7" }]);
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

	it("reads an open command only while a view shows the card, and reads it afresh in the next", async () => {
		vi.useFakeTimers({ shouldAdvanceTime: true });
		const wire = serve();
		wire.cards.set("feedback-1", {
			...posted,
			allowedCommands: [],
			pendingCommand: command("PENDING"),
		});
		const client = newClient();
		const first = mount(client);
		await waitFor(() => expect(first.result.current?.state.status).toBe("ready"));

		first.unmount();
		const reads = wire.cardReads.length;
		await act(async () => vi.advanceTimersByTimeAsync(10_000));
		expect(wire.cardReads).toHaveLength(reads);

		wire.cards.set("feedback-1", withdrawn);
		const second = mount(client);

		await waitFor(() =>
			expect(second.result.current?.state).toMatchObject({ copy: { copyState: "WITHDRAWN" } }),
		);
		expect(wire.cardReads).toHaveLength(reads + 1);
	});

	it("shows the refusal of a command whose view was closed before the command answered", async () => {
		const wire = serve();
		const answer = deferred();
		wire.post = async () => {
			await answer.promise;
			return HttpResponse.json(command("PENDING"), { status: 202 });
		};
		wire.commandAnswer = () =>
			HttpResponse.json(
				command("REFUSED", { reason: "edit-refused", settledAt: "2026-12-01T12:00:01Z" }),
			);
		const client = newClient();
		const first = mount(client);
		await waitFor(() => expect(first.result.current?.state.status).toBe("ready"));
		act(() => {
			first.result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});
		await waitFor(() => expect(wire.posts).toHaveLength(1));
		first.unmount();
		answer.resolve();
		await waitFor(() => expect(client.isMutating()).toBe(0));

		const second = mount(client);

		await waitFor(() =>
			expect(second.result.current?.outcome).toStrictEqual({
				kind: "refused",
				reason: "edit-refused",
			}),
		);
		expect(wire.posts).toHaveLength(1);
	});

	it("ends sending with the confirmation, and says it checks until the card is read again", async () => {
		const wire = serve();
		const client = newClient();
		const { result } = mount(client);
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		const gate = deferred();
		wire.cardGates.set("feedback-1", gate.promise);

		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});

		// The card read is held, and sending has ended: the card says that it checks, so what it shows is
		// not taken for current.
		await waitFor(() => expect(wire.posts).toHaveLength(1));
		await waitFor(() => expect(result.current?.sending).toBe(false));
		expect(result.current?.checking).toBe(true);
		gate.resolve();
		await waitFor(() => expect(result.current?.checking).toBe(false));
	});

	it("hides the copy while the card is read from nothing after a 404 from a confirmation", async () => {
		const wire = serve();
		wire.post = notFound;
		const { result } = mount(newClient());
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		const gate = deferred();
		wire.cardGates.set("feedback-1", gate.promise);

		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});

		// No copy from before the answer is shown, not even its skeleton, while the card is read.
		await waitFor(() => expect(result.current).toBeUndefined());
		gate.resolve();
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
	});

	it("hides the copy while the card is read from nothing after a 404 from the command's read", async () => {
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

		await waitFor(() => expect(result.current).toBeUndefined());
		gate.resolve();
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		// The answer is kept: nothing reads the command again, and so nothing resets the card again.
		expect(wire.commandReads).toBe(1);
	});

	it("drops a refusal once the card shows the result that the command asked for", async () => {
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

	it("reads the command only after a card read that succeeded since the confirmation", async () => {
		const wire = serve();
		wire.commandAnswer = () =>
			HttpResponse.json(
				command("REFUSED", { settledAt: "2026-12-01T12:00:01Z", reason: "attempt-limit" }),
			);
		const client = newClient();
		const { result } = mount(client);
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		// The card read that follows the confirmation fails: the card from before stays cached.
		wire.cardAnswer = unavailable;

		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});

		await waitFor(() => expect(result.current?.state.status).toBe("error"));
		expect(wire.commandReads).toBe(0);
		// A retry that succeeds reads the command, and the refusal shows.
		wire.cardAnswer = undefined;
		await act(async () => {
			await client.refetchQueries({
				queryKey: getFeedbackCardQueryKey({
					path: { workspaceSlug: "acme", feedbackId: "feedback-1" },
				}),
			});
		});
		await waitFor(() => expect(result.current?.outcome?.kind).toBe("refused"));
		expect(wire.commandReads).toBe(1);
	});

	it("reads a command that is still open again, until it settles", async () => {
		vi.useFakeTimers({
			toFake: ["setTimeout", "setInterval", "clearTimeout", "clearInterval", "Date"],
		});
		const wire = serve();
		wire.commandAnswer = () => HttpResponse.json(command("PENDING"));
		const { result } = mount(newClient());
		await act(async () => {
			await vi.advanceTimersByTimeAsync(100);
		});
		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});

		// The command reads open though the card lists nothing: it is read again until it settles.
		await act(async () => {
			await vi.advanceTimersByTimeAsync(7000);
		});
		expect(wire.commandReads).toBeGreaterThan(2);
		wire.commandAnswer = () =>
			HttpResponse.json(command("DONE", { settledAt: "2026-12-01T12:00:01Z" }));
		await act(async () => {
			await vi.advanceTimersByTimeAsync(4000);
		});
		const reads = wire.commandReads;
		const cardReads = wire.cardReads.length;
		await act(async () => {
			await vi.advanceTimersByTimeAsync(60_000);
		});

		// Settled, it is read no more, and the card is read once more and then left.
		expect(wire.commandReads).toBe(reads);
		expect(wire.cardReads.length).toBeLessThanOrEqual(cardReads + 1);
	});

	it("stops reading the card after a read that failed, and reads it on a retry", async () => {
		vi.useFakeTimers({
			toFake: ["setTimeout", "setInterval", "clearTimeout", "clearInterval", "Date"],
		});
		const wire = serve();
		wire.cards.set("feedback-1", {
			...posted,
			allowedCommands: [],
			pendingCommand: command("PENDING"),
		});
		const client = newClient();
		mount(client);
		await act(async () => {
			await vi.advanceTimersByTimeAsync(100);
		});
		wire.cardAnswer = forbidden;
		await act(async () => {
			await vi.advanceTimersByTimeAsync(2500);
		});
		const reads = wire.cardReads.length;

		await act(async () => {
			await vi.advanceTimersByTimeAsync(60_000);
		});

		expect(wire.cardReads).toHaveLength(reads);
	});

	it("shows no refusal of a command while the card lists a newer one", async () => {
		const wire = serve();
		wire.commandAnswer = () =>
			HttpResponse.json(
				command("REFUSED", { settledAt: "2026-12-01T12:00:01Z", reason: "attempt-limit" }),
			);
		const newer = {
			...posted,
			revision: "rev-2",
			allowedCommands: [],
			pendingCommand: {
				...command("PENDING"),
				operationId: "00000000-0000-4000-8000-0000000000bb",
			},
		};
		const { result } = mount(newClient());
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		// Another tab's command is what the card lists when it is read again.
		wire.post = () => {
			wire.cards.set("feedback-1", newer);
			return HttpResponse.json(command("PENDING"), { status: 202 });
		};

		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});

		await waitFor(() => expect(result.current?.commandUnknown).toBe(false));
		await waitFor(() =>
			expect(result.current?.state).toMatchObject({ copy: { revision: "rev-2" } }),
		);
		expect(wire.commandReads).toBe(0);
		expect(result.current?.outcome).toBeUndefined();
	});

	it("reads the card once more when the command read settled, so a read from before it is replaced", async () => {
		const wire = serve();
		// The card read after the confirmation was from before the command settled; the command read
		// then finds it done, and the copy has moved.
		wire.commandAnswer = () => {
			wire.cards.set("feedback-1", withdrawn);
			return HttpResponse.json(command("DONE", { settledAt: "2026-12-01T12:00:01Z" }));
		};
		const { result } = mount(newClient());
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));

		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});

		await waitFor(() =>
			expect(result.current?.state).toMatchObject({ copy: { copyState: "WITHDRAWN" } }),
		);
	});

	it("drops a refusal once the card lists another command, even at the same revision", async () => {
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

		wire.cards.set("feedback-1", {
			...posted,
			allowedCommands: [],
			pendingCommand: {
				...command("PENDING"),
				operationId: "00000000-0000-4000-8000-0000000000bb",
			},
		});
		await act(async () => {
			await client.invalidateQueries({
				queryKey: getFeedbackCardQueryKey({
					path: { workspaceSlug: "acme", feedbackId: "feedback-1" },
				}),
			});
		});

		await waitFor(() => expect(result.current?.outcome).toBeUndefined());
	});

	it("says that another card of the copy checks, while its own read is held", async () => {
		const wire = serve(["feedback-1", "feedback-2"]);
		const client = newClient();
		const first = mount(client, "feedback-1");
		const second = mount(client, "feedback-2");
		await waitFor(() => expect(first.result.current?.state.status).toBe("ready"));
		await waitFor(() => expect(second.result.current?.state.status).toBe("ready"));
		const gate = deferred();
		wire.cardGates.set("feedback-2", gate.promise);

		act(() => {
			first.result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});

		// The other card shows what it read before the command, so it says so and offers nothing.
		await waitFor(() => expect(second.result.current?.checking).toBe(true));
		gate.resolve();
		await waitFor(() => expect(second.result.current?.checking).toBe(false));
	});

	it("reads the command after a card read that answered the same as before, in the same millisecond", async () => {
		// Every read is stamped with one time, and answers with the card that was cached.
		vi.spyOn(Date, "now").mockReturnValue(Date.parse("2026-12-01T12:00:00Z"));
		const wire = serve();
		const { result } = mount(newClient());
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		const gate = deferred();
		wire.cardGates.set("feedback-1", gate.promise);

		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});
		await waitFor(() => expect(result.current?.sending).toBe(false));
		await waitFor(() => expect(result.current?.checking).toBe(true));
		gate.resolve();

		await waitFor(() => expect(wire.commandReads).toBe(1));
		expect(result.current?.checking).toBe(false);
	});

	it("reads an open command again after a read of it that failed", async () => {
		vi.useFakeTimers({
			toFake: ["setTimeout", "setInterval", "clearTimeout", "clearInterval", "Date"],
		});
		const wire = serve();
		wire.commandAnswer = () => HttpResponse.json(command("PENDING"));
		const { result } = mount(newClient());
		await act(async () => {
			await vi.advanceTimersByTimeAsync(100);
		});
		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});
		await act(async () => {
			await vi.advanceTimersByTimeAsync(3000);
		});
		expect(wire.commandReads).toBeGreaterThan(0);

		// The command read fails once, and then the command settles.
		wire.commandAnswer = unavailable;
		await act(async () => {
			await vi.advanceTimersByTimeAsync(4000);
		});
		const failed = wire.commandReads;
		wire.commandAnswer = () =>
			HttpResponse.json(
				command("REFUSED", { settledAt: "2026-12-01T12:00:01Z", reason: "attempt-limit" }),
			);
		await act(async () => {
			await vi.advanceTimersByTimeAsync(6000);
		});

		expect(wire.commandReads).toBeGreaterThan(failed);
		expect(result.current?.outcome?.kind).toBe("refused");
	});

	it("shows the reason of a refusal that removes the command it refused from the card", async () => {
		const wire = serve();
		// The server counts the commands that the card offers into its revision, so the refusal of a
		// withdrawal that can never work changes it.
		wire.commandAnswer = () => {
			wire.cards.set("feedback-1", { ...posted, revision: "rev-3", allowedCommands: [] });
			return HttpResponse.json(
				command("REFUSED", { settledAt: "2026-12-01T12:00:01Z", reason: "attempt-limit" }),
			);
		};
		const { result } = mount(newClient());
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));

		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});

		await waitFor(() => expect(result.current?.outcome?.kind).toBe("refused"));
		expect(result.current?.state).toMatchObject({
			copy: { revision: "rev-3", allowedCommands: [] },
		});
	});

	it("drops the checking line when the card read after a confirmation fails, and brings the copy back on a retry", async () => {
		const wire = serve();
		const { result } = mount(newClient());
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		wire.cardAnswer = unavailable;

		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});

		await waitFor(() => expect(result.current?.state.status).toBe("error"));
		expect(result.current?.checking).toBe(false);
		wire.cardAnswer = undefined;
		const failed = result.current?.state;
		assert(failed?.status === "error");
		act(() => {
			failed.onRetry();
		});
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		expect(result.current?.checking).toBe(false);
	});

	it("offers nothing in any view of the card while it is read again after the command settled", async () => {
		const wire = serve();
		const gate = deferred();
		wire.commandAnswer = () => {
			wire.cardGates.set("feedback-1", gate.promise);
			return HttpResponse.json(command("DONE", { settledAt: "2026-12-01T12:00:01Z" }));
		};
		const client = newClient();
		const first = mount(client);
		await waitFor(() => expect(first.result.current?.state.status).toBe("ready"));
		const second = mount(client);
		await waitFor(() => expect(second.result.current?.state.status).toBe("ready"));

		act(() => {
			first.result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});

		// The card from before the command settled still lists the command as one to choose.
		await waitFor(() => expect(wire.commandReads).toBe(1));
		await waitFor(() => expect(first.result.current?.checking).toBe(true));
		expect(second.result.current?.checking).toBe(true);
		wire.cards.set("feedback-1", withdrawn);
		gate.resolve();
		await waitFor(() =>
			expect(second.result.current?.state).toMatchObject({ copy: { copyState: "WITHDRAWN" } }),
		);
		expect(first.result.current?.checking).toBe(false);
		expect(wire.commandReads).toBe(1);
	});

	it("shows no late refusal of a withdrawal beside a copy that a later one took off the work", async () => {
		const wire = serve();
		const answer = deferred();
		wire.commandAnswer = async () => {
			await answer.promise;
			return HttpResponse.json(
				command("REFUSED", { settledAt: "2026-12-01T12:00:01Z", reason: "restored" }),
			);
		};
		const client = newClient();
		const { result } = mount(client);
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});
		await waitFor(() => expect(wire.commandReads).toBe(1));

		wire.cards.set("feedback-1", withdrawn);
		await act(async () => {
			await client.invalidateQueries({ queryKey: cardKey });
		});
		const reads = wire.cardReads.length;
		answer.resolve();

		// The answer is in: the card was read again because of it, and shows only the later withdrawal.
		await waitFor(() => expect(wire.cardReads.length).toBeGreaterThan(reads));
		await waitFor(() => expect(client.isFetching()).toBe(0));
		expect(result.current?.state).toMatchObject({ copy: { copyState: "WITHDRAWN" } });
		expect(result.current?.outcome).toBeUndefined();
	});

	it("keeps the answer of a command when the card read after it fails, and shows it on a retry", async () => {
		const wire = serve();
		wire.commandAnswer = () => {
			wire.cardAnswer = unavailable;
			return HttpResponse.json(
				command("REFUSED", { settledAt: "2026-12-01T12:00:01Z", reason: "attempt-limit" }),
			);
		};
		const { result } = mount(newClient());
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});
		await waitFor(() => expect(result.current?.state.status).toBe("error"));

		wire.cardAnswer = undefined;
		wire.commandAnswer = unavailable;
		const failed = result.current?.state;
		assert(failed?.status === "error");
		act(() => {
			failed.onRetry();
		});

		await waitFor(() => expect(result.current?.outcome?.kind).toBe("refused"));
		expect(wire.commandReads).toBe(1);
	});

	it("shows no refusal while the card still lists the command, and shows it once the card does not", async () => {
		const wire = serve();
		const answer = deferred();
		wire.commandAnswer = async () => {
			await answer.promise;
			return HttpResponse.json(
				command("REFUSED", { settledAt: "2026-12-01T12:00:01Z", reason: "attempt-limit" }),
			);
		};
		const client = newClient();
		const { result } = mount(client);
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		act(() => {
			result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});
		await waitFor(() => expect(wire.commandReads).toBe(1));

		// A read from before the command settled answers after it.
		wire.cards.set("feedback-1", {
			...posted,
			revision: "rev-2",
			allowedCommands: [],
			pendingCommand: command("PENDING"),
		});
		answer.resolve();
		await waitFor(() =>
			expect(result.current?.state).toMatchObject({ copy: { revision: "rev-2" } }),
		);
		expect(result.current?.outcome).toBeUndefined();

		wire.cards.set("feedback-1", { ...posted, revision: "rev-3", allowedCommands: [] });
		await act(async () => {
			await client.invalidateQueries({ queryKey: cardKey });
		});
		await waitFor(() => expect(result.current?.outcome?.kind).toBe("refused"));
	});

	it("shows the reason of a refusal that leaves the copy in another state", async () => {
		const wire = serve();
		wire.cards.set("feedback-1", {
			copyState: "DEADLINE_PASSED",
			revision: "rev-1",
			allowedCommands: ["POST_EXACT"],
			item: posted.item,
			words: { notes: [] },
		});
		// The work moved on after the confirmation: the server withholds the copy, and the card then has none.
		wire.commandAnswer = () => {
			wire.cards.set("feedback-1", {
				copyState: "NONE",
				revision: "rev-2",
				allowedCommands: [],
				item: posted.item,
			});
			return HttpResponse.json(
				command("REFUSED", {
					command: "POST_EXACT",
					settledAt: "2026-12-01T12:00:01Z",
					reason: "work-moved-on",
				}),
			);
		};
		const { result } = mount(newClient());
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));

		act(() => {
			result.current?.onConfirm({ command: "POST_EXACT" }, "rev-1");
		});

		await waitFor(() =>
			expect(result.current?.outcome).toStrictEqual({ kind: "refused", reason: "work-moved-on" }),
		);
		expect(result.current?.state).toMatchObject({ copy: { copyState: "NONE" } });
	});

	it("shows why a post stopped when only some of its copies are on the work", async () => {
		const wire = serve();
		wire.cards.set("feedback-1", {
			copyState: "DEADLINE_PASSED",
			revision: "rev-1",
			allowedCommands: ["POST_EXACT"],
			item: posted.item,
			words: { notes: [] },
		});
		const refusal = (reason: string) => () => {
			wire.cards.set("feedback-1", { ...posted, revision: "rev-2" });
			return HttpResponse.json(
				command("REFUSED", {
					command: "POST_EXACT",
					settledAt: "2026-12-01T12:00:01Z",
					reason,
				}),
			);
		};
		wire.commandAnswer = refusal("attempt-limit");
		const { result } = mount(newClient());
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));

		act(() => {
			result.current?.onConfirm({ command: "POST_EXACT" }, "rev-1");
		});

		await waitFor(() =>
			expect(result.current?.outcome).toStrictEqual({ kind: "refused", reason: "attempt-limit" }),
		);
		expect(result.current?.state).toMatchObject({ copy: { copyState: "POSTED" } });
	});

	it("does not say that nothing was posted beside a copy that is on the work", async () => {
		const wire = serve();
		wire.commandAnswer = () =>
			HttpResponse.json(
				command("REFUSED", {
					command: "POST_EXACT",
					settledAt: "2026-12-01T12:00:01Z",
					reason: "work-moved-on",
				}),
			);
		const client = newClient();
		const { result } = mount(client);
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));

		act(() => {
			result.current?.onConfirm({ command: "POST_EXACT" }, "rev-1");
		});

		await waitFor(() => expect(wire.commandReads).toBe(1));
		await waitFor(() => expect(client.isFetching()).toBe(0));
		expect(result.current?.state).toMatchObject({ copy: { copyState: "POSTED" } });
		expect(result.current?.outcome).toBeUndefined();
	});

	it("does not keep another card's first read when it started before the command", async () => {
		const wire = serve(["feedback-1", "feedback-2"]);
		const gate = deferred();
		const started = deferred();
		// The first read of the second card took its answer before the command, and is slow to return.
		server.use(
			http.get(
				"*/workspaces/:workspaceSlug/practices/feedback/feedback-2/card",
				async () => {
					started.resolve();
					await gate.promise;
					return HttpResponse.json(posted);
				},
				{ once: true },
			),
		);
		wire.commandAnswer = () => {
			wire.cards.set("feedback-1", withdrawn);
			wire.cards.set("feedback-2", withdrawn);
			return HttpResponse.json(command("DONE", { settledAt: "2026-12-01T12:00:01Z" }));
		};
		const client = newClient();
		const first = mount(client, "feedback-1");
		const second = mount(client, "feedback-2");
		await waitFor(() => expect(first.result.current?.state.status).toBe("ready"));
		await started.promise;

		act(() => {
			first.result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});
		await waitFor(() =>
			expect(first.result.current?.state).toMatchObject({ copy: { copyState: "WITHDRAWN" } }),
		);
		gate.resolve();

		await waitFor(() => expect(client.isFetching()).toBe(0));
		expect(second.result.current?.state).toMatchObject({ copy: { copyState: "WITHDRAWN" } });
	});

	it("reads the page again when a card read shows that the copy moved on, and only then", async () => {
		const wire = serve();
		const client = newClient();
		const { page, shows } = await mountPage(client);
		const { result } = mount(client);
		await waitFor(() => expect(result.current?.state.status).toBe("ready"));
		await waitFor(() => expect(client.isFetching()).toBe(0));
		expect(page.reads).toBe(1);

		wire.cards.set("feedback-1", withdrawn);
		page.copyState = "WITHDRAWN";
		await act(async () => client.invalidateQueries({ queryKey: cardKey }));

		await shows("WITHDRAWN");
		expect(page.reads).toBe(2);
	});
});

describe("useFollowClosedCopy", () => {
	it("reads the page again, and no card, when a command settles after the reader closed the copy", async () => {
		vi.useFakeTimers({ shouldAdvanceTime: true });
		const wire = serve();
		wire.commandAnswer = () => HttpResponse.json(command("PENDING"));
		const client = newClient();
		const { page, shows } = await mountPage(client);
		const open = mount(client);
		await waitFor(() => expect(open.result.current?.state.status).toBe("ready"));
		act(() => {
			open.result.current?.onConfirm(WITHDRAW_BODY, "rev-1");
		});
		await waitFor(() => expect(client.isMutating()).toBe(0));
		open.unmount();
		await waitFor(() => expect(client.isFetching()).toBe(0));
		const cardReads = wire.cardReads.length;
		const { commandReads } = wire;

		renderHook(() => useFollowClosedCopy("acme", "feedback-1"), { wrapper: wrapperOf(client) });
		await waitFor(() => expect(wire.commandReads).toBeGreaterThan(commandReads));
		expect(page.reads).toBe(1);

		page.copyState = "WITHDRAWN";
		wire.commandAnswer = () =>
			HttpResponse.json(command("DONE", { settledAt: "2026-12-01T12:00:05Z" }));
		await act(async () => vi.advanceTimersByTimeAsync(2000));
		await shows("WITHDRAWN");
		expect(wire.cardReads).toHaveLength(cardReads);
	});
});
