import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { afterEach, beforeAll, expect, it } from "vitest";

import type { EvidenceThread } from "@/api/types.gen";
import {
	BoardEvidenceReader,
	BoardEvidenceReaderContext,
	EvidenceReaderContext,
	OwnEvidenceReader,
} from "@/hooks/use-evidence";
import { EvidenceExcerpt } from "@/integrations/citations/EvidenceFrame";
import {
	board,
	conversation,
	diff,
	feedback,
	messages,
	passage,
} from "@/integrations/citations/fixtures";
import { BoardResultEvidence, ResultEvidence } from "@/integrations/citations/ResultEvidence";
import { articleRef, unavailable } from "@/integrations/items/token-fixtures";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { toWire } from "@/test/to-wire";

// Load the renderer before timing the two separate evidence requests.
beforeAll(async () => {
	await import("@/integrations/citations/EvidenceExcerpt");
});
afterEach(cleanup);

const resultId = "e62ccf79-d064-4ad0-9c2a-a3683f8fc904";
const workspaceSlug = "harbor";
const own = { workspaceSlug, reader: "lane", Reader: OwnEvidenceReader };
const request = {
	boardKey: "6b1c56cc-3759-472c-9bb0-171a123829c9",
	reviewId: "18585b46-bdf2-474f-8afb-c720765dc8a1",
	resultId,
	index: 2,
};
const endpoint = `*/workspaces/harbor/practices/results/${resultId}/evidence`;

it("reads the exact problem occurrence and requests its discussion separately", async () => {
	const user = userEvent.setup();
	const problemId = "32fe597e-4439-4176-9f2d-cb1d3448a5e5";
	const reads = problemReads();
	const client = new QueryClient();
	render(
		<QueryClientProvider client={client}>
			<EvidenceReaderContext value={own}>
				<ResultEvidence resultId={resultId} locator={{ piece: "PROBLEM", problemId, index: 4 }} />
			</EvidenceReaderContext>
		</QueryClientProvider>,
	);
	expect(client.getQueryCache().getAll()).toHaveLength(0);
	await user.click(screen.getByRole("button", { name: "Show context for citation 5" }));
	const discussion = await screen.findByRole("button", { name: "Show discussion" });
	expect(reads).toStrictEqual([{ index: "4", problemId }]);
	await user.click(discussion);
	await screen.findByText("Unresolved");
	expect(reads).toStrictEqual([
		{ index: "4", problemId },
		{ index: "4", problemId, discussion: "true" },
	]);
});

it("rechecks a fresh-looking cached quote on each open and drops it on refusal", async () => {
	const user = userEvent.setup();
	const client = new QueryClient({
		defaultOptions: { queries: { gcTime: Infinity, staleTime: Infinity } },
	});
	const { next, count } = recheckReads();
	render(
		<QueryClientProvider client={client}>
			<EvidenceReaderContext value={own}>
				<section aria-label="First copy">
					<ResultEvidence resultId={resultId} locator={{ piece: "CITATION", index: 0 }} />
				</section>
				<section aria-label="Second copy">
					<ResultEvidence resultId={resultId} locator={{ piece: "CITATION", index: 0 }} />
				</section>
			</EvidenceReaderContext>
		</QueryClientProvider>,
	);
	const first = within(screen.getByRole("region", { name: "First copy" }));
	const second = within(screen.getByRole("region", { name: "Second copy" }));
	await user.click(first.getByRole("button"));
	const quote = await first.findByText("Original wording");
	expect(quote.closest("[data-agent-hidden]")).not.toBeNull();
	await user.click(second.getByRole("button"));
	await waitFor(() => expect(count()).toBe(2));
	expect(second.queryByText("Original wording")).toBeNull();
	next.resolve();
	await second.findByText("This evidence isn’t available.");
	await first.findByText("This evidence isn’t available.");
	expect(screen.queryByText("Original wording")).toBeNull();
});

it("closes the old evidence when its reader, workspace or locator changes", async () => {
	const user = userEvent.setup();
	const client = new QueryClient();
	const reads: unknown[] = [];
	server.use(
		http.get(
			"*/workspaces/:slug/practices/results/:id/evidence/QUESTION",
			({ params, request: incoming }) => {
				reads.push([params.slug, new URL(incoming.url).searchParams.get("index")]);
				return HttpResponse.json({ kind: "QUOTE", quote: "For this person", omissions: [] });
			},
		),
	);
	function page(reader: string, slug: string, index: number) {
		return (
			<QueryClientProvider client={client}>
				<EvidenceReaderContext value={{ reader, workspaceSlug: slug, Reader: OwnEvidenceReader }}>
					<ResultEvidence resultId={resultId} locator={{ piece: "QUESTION", index }} />
				</EvidenceReaderContext>
			</QueryClientProvider>
		);
	}
	const view = render(page("lane", "harbor", 0));
	for (const change of [
		page("robin", "harbor", 0),
		page("robin", "island", 0),
		page("robin", "island", 1),
	]) {
		await user.click(screen.getByRole("button", { name: "Show context for question 1" }));
		await screen.findByText("For this person");
		view.rerender(change);
		expect(screen.queryByText("For this person")).toBeNull();
		expect(screen.getByRole("button").getAttribute("aria-expanded")).toBe("false");
	}
	expect(reads).toStrictEqual([
		["harbor", "0"],
		["harbor", "0"],
		["island", "0"],
	]);
});

it("never shares a pending request between readers of the same URL", async () => {
	const user = userEvent.setup();
	const { pending, count } = concurrentReads();
	render(
		<QueryClientProvider client={new QueryClient()}>
			{["lane", "robin"].map((reader) => (
				<EvidenceReaderContext key={reader} value={{ ...own, reader }}>
					<section aria-label={reader}>
						<ResultEvidence resultId={resultId} locator={{ piece: "COMMENT" }} />
					</section>
				</EvidenceReaderContext>
			))}
		</QueryClientProvider>,
	);
	const lane = within(screen.getByRole("region", { name: "lane" }));
	const robin = within(screen.getByRole("region", { name: "robin" }));
	await user.click(lane.getByRole("button"));
	await waitFor(() => expect(count()).toBe(1));
	await user.click(robin.getByRole("button"));
	try {
		await robin.findByText("This evidence isn’t available.");
	} finally {
		pending.resolve();
	}
	await lane.findByText(feedback.text);
	expect(robin.queryByText(feedback.text)).toBeNull();
});

it("keeps board content out of the personal view even if the request returns a section", async () => {
	const user = userEvent.setup();
	server.use(http.get(`${endpoint}/EXAMPLE`, () => HttpResponse.json(toWire(board))));
	render(
		<QueryClientProvider client={new QueryClient()}>
			<EvidenceReaderContext value={own}>
				<ResultEvidence resultId={resultId} locator={{ piece: "EXAMPLE" }} />
				<BoardResultEvidence {...request} />
			</EvidenceReaderContext>
		</QueryClientProvider>,
	);
	expect(screen.queryByRole("button", { name: /board selection/u })).toBeNull();
	await user.click(screen.getByRole("button", { name: "Show example in context" }));
	await screen.findByText("This evidence isn’t available.");
	expect(screen.queryByText("Night service")).toBeNull();
});

it("uses the editor session and the board observation ID for a board citation", async () => {
	const user = userEvent.setup();
	let authorized = false;
	server.use(
		http.get(
			`*/workspaces/harbor/host/boards/${request.boardKey}/reviews/${request.reviewId}/results/${resultId}/evidence/2`,
			({ request: incoming }) => {
				authorized = incoming.headers.get("authorization") === "Bearer editor-session";
				return HttpResponse.json(toWire(board));
			},
		),
	);
	render(
		<QueryClientProvider client={new QueryClient()}>
			<BoardEvidenceReaderContext
				value={{
					workspaceSlug,
					reader: "lane",
					auth: () => "editor-session",
					Reader: BoardEvidenceReader,
				}}
			>
				<BoardResultEvidence {...request} />
				<ResultEvidence resultId={resultId} locator={{ piece: "HEADER" }} />
			</BoardEvidenceReaderContext>
		</QueryClientProvider>,
	);
	expect(screen.getAllByRole("button")).toHaveLength(1);
	await user.click(screen.getByRole("button", { name: "Show board selection 3" }));
	await screen.findByText("Night service");
	expect(authorized).toBe(true);
});

it("shows a released passage without a native renderer and removes it when the source is withheld", async () => {
	const piece = { ...passage, source: articleRef };
	const { rerender } = render(<EvidenceExcerpt state={{ status: "ready", piece }} />);
	const quote = await screen.findByText(/Show the date when the train crosses midnight/u);
	expect(quote.closest("[data-agent-hidden]")).not.toBeNull();
	const link = screen.getByRole("link", { name: /Quillroom/u });
	expect(link.getAttribute("href")).toBe(articleRef.url);

	rerender(
		<EvidenceExcerpt state={{ status: "ready", piece: { ...piece, source: unavailable } }} />,
	);
	screen.getByText("This evidence isn’t available.");
	expect(screen.queryByRole("link")).toBeNull();
	expect(screen.queryByText(/Show the date when the train crosses midnight/u)).toBeNull();
});

it("omits a refused message and its words without shifting the cited occurrence", async () => {
	const piece = {
		...messages,
		turns: replaceTurn(0, { ...turnAt(0), message: { availability: "UNAVAILABLE" } }),
	};
	render(<EvidenceExcerpt state={{ status: "ready", piece }} />);
	const target = await screen.findByText("Cited message");
	expect(target.closest("li")?.textContent).toContain("Rae Bell");
	expect(screen.queryByText(/The platform signs/u)).toBeNull();
});

it("withholds the surrounding conversation if its cited author is unavailable", async () => {
	const piece = {
		...messages,
		turns: replaceTurn(messages.selected, {
			...turnAt(messages.selected),
			author: { availability: "UNAVAILABLE" },
		}),
	};
	render(<EvidenceExcerpt state={{ status: "ready", piece }} />);
	await screen.findByText("This evidence isn’t available.");
	expect(screen.queryByRole("list")).toBeNull();
	expect(screen.queryByText(/The platform signs/u)).toBeNull();
});

it("does not display an extracted suggestion when the comment is unavailable", async () => {
	const piece = {
		...diff,
		comment: { ...diff.comment, message: { availability: "UNAVAILABLE" as const } },
	};
	render(<EvidenceExcerpt state={{ status: "ready", piece }} discussion="Show discussion" />);
	await screen.findByText("Selected new line");
	expect(screen.queryByText(diff.suggestion)).toBeNull();
	expect(screen.queryByText("Show discussion")).toBeNull();
});

it("keeps the rest of the board private when a different source uses the selected ID", async () => {
	const nodes = otherBoardNodes();
	render(<EvidenceExcerpt state={{ status: "ready", piece: { ...board, nodes } }} />);
	await screen.findByText("This board selection isn’t available.");
	expect(screen.queryByText("Night service")).toBeNull();
	expect(screen.queryByText("Depart 23:57 on Friday")).toBeNull();
});

function problemReads() {
	const reads: Record<string, string>[] = [];
	server.use(
		http.get(`${endpoint}/PROBLEM`, ({ request: incoming }) => {
			const params = Object.fromEntries(new URL(incoming.url).searchParams);
			reads.push(params);
			return HttpResponse.json(toWire(params.discussion === "true" ? conversation : diff));
		}),
	);
	return reads;
}

function recheckReads() {
	const next = deferred();
	let reads = 0;
	server.use(
		http.get(`${endpoint}/CITATION`, async () => {
			reads += 1;
			if (reads === 1) {
				return HttpResponse.json({
					kind: "QUOTE",
					quote: "Original wording",
					omissions: ["Only this quote is available."],
				});
			}
			await next.promise;
			return HttpResponse.json({ kind: "UNAVAILABLE" });
		}),
	);
	return { next, count: () => reads };
}

function concurrentReads() {
	const pending = deferred();
	let reads = 0;
	server.use(
		http.get(`${endpoint}/COMMENT`, async () => {
			reads += 1;
			if (reads === 1) {
				await pending.promise;
				return HttpResponse.json(toWire(feedback));
			}
			return HttpResponse.json({ kind: "UNAVAILABLE" });
		}),
	);
	return { pending, count: () => reads };
}

function turnAt(index: number) {
	const turn = messages.turns[index];
	if (!turn) {
		throw new Error("Missing turn");
	}
	return turn;
}

function otherBoardNodes() {
	const nodes = board.nodes.map((node) => {
		const { element } = node;
		if (element.id !== board.selectedId) {
			return node;
		}
		return {
			...node,
			element: { ...element, origin: { ...element.origin, sourceKey: "another-board-connection" } },
		};
	});
	return nodes;
}

function replaceTurn(index: number, turn: EvidenceThread["turns"][number]) {
	return messages.turns.map((original, position) => (position === index ? turn : original));
}
