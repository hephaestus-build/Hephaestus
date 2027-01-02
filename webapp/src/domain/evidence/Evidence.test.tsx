import { cleanup, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, assert, beforeAll, describe, expect, it, vi } from "vitest";

import type { EvidencePiece, EvidenceThread } from "@/api/types.gen";

import { CitablePart, CitableParts } from "@/domain/items/ArrivalTarget";
import { articleRef, unavailable } from "@/domain/items/token-fixtures";
import { PartOnly, ReviewedItem } from "./evidence-scope";
import { EvidenceExcerpt } from "./EvidenceFrame";
import {
	board,
	conversation,
	diff,
	discussion,
	feedback,
	header,
	messages,
	passage,
} from "./fixtures";
import { RunEvidence, TrialEvidence } from "./StoredPassage";

beforeAll(async () => {
	await import("./EvidenceExcerpt");
});
afterEach(cleanup);

const ready = (piece: EvidencePiece) => ({ status: "ready", piece }) as const;
const show = (value: EvidencePiece) => render(<EvidenceExcerpt state={ready(value)} />);

/** The same message ids as the page holds them: under their conversation. */
const onPage = messages.turns.map((turn) => ({
	...turn,
	message: { ...turn.message, id: `${messages.source.id}/${turn.message.id}` },
}));

describe("one released piece of evidence", () => {
	it("says that it is not available, and keeps the finding beside it", () => {
		render(<EvidenceExcerpt state={ready({ kind: "UNAVAILABLE" })}>The finding.</EvidenceExcerpt>);
		screen.getByText("This evidence isn’t available.");
		screen.getByText("The finding.");
	});

	it("reads again on Retry after a failed read, and says that it is loading before", async () => {
		const onRetry = vi.fn();
		const view = render(<EvidenceExcerpt state={{ status: "loading" }} />);
		screen.getByRole("status");
		view.unmount();
		render(
			<EvidenceExcerpt
				state={{ status: "error", error: { status: 500 }, pending: false, onRetry }}
			/>,
		);
		screen.getByText("Couldn’t load this evidence");
		await userEvent.click(screen.getByRole("button", { name: /^Retry/u }));
		expect(onRetry).toHaveBeenCalledOnce();
	});

	it("shows a changed line with its comment, the change that was suggested and the discussion", async () => {
		show({ ...diff, thread: { ...conversation, source: diff.source } });
		await screen.findByText("Suggested change");
		await userEvent.click(screen.getByRole("button", { name: "Show discussion" }));
		await screen.findByText(/those times can match/u);
		screen.getByText("Only nearby comments from the reviewed discussion appear here.");
	});

	it("shows a cited message alone, with its context on demand", async () => {
		show(messages);
		await screen.findByText(/I can reproduce it/u);
		screen.getByText("Cited message");
		expect(screen.queryByText(/westbound route/u)).toBeNull();
		await userEvent.click(screen.getByRole("button", { name: "Show context" }));
		screen.getByText(/westbound route/u);
		screen.getByRole("button", { name: "Hide context" });
	});

	it("does not show a cited message that was deleted", async () => {
		show({ ...messages, turns: [], selected: 0, omissions: [] });
		await screen.findByText("This evidence isn’t available.");
	});

	it.each([
		[discussion, "Cited comment"],
		[passage, "Only the lines around this quote appear here."],
		[header, "The current state isn’t available."],
		[feedback, "This preview omits the delivery footer. The comment on the work may have changed."],
	])("says what the excerpt holds and leaves out: %#", async (value, text) => {
		show(value);
		await screen.findByText(text);
	});

	it("leaves out an excerpt that is not of the mounted part", () => {
		const view = render(
			<PartOnly value>
				<EvidenceExcerpt state={ready(passage)} />
			</PartOnly>,
		);
		expect(view.container.textContent).toBe("");
	});

	it("points at the message on the page instead of copying it", async () => {
		const [, cited] = messages.turns;
		assert(cited);
		render(
			<ReviewedItem value={messages.source}>
				<CitableParts>
					<CitablePart messageTs={cited.message.id} text={cited.text} />
					<EvidenceExcerpt state={ready({ ...messages, turns: onPage })}>
						The finding.
					</EvidenceExcerpt>
				</CitableParts>
			</ReviewedItem>,
		);
		await screen.findByRole("link", { name: "View message" });
		screen.getByText("The finding.");
	});
});

describe("the passages that a run or a test cites", () => {
	it("says that a passage was withheld, with or without its location", () => {
		render(<RunEvidence place={{ source: "scm.pull-request.diff", path: "src/a.ts", line: 2 }} />);
		screen.getByText("Not quoted. The passage was withheld, so only its location was kept.");
		cleanup();
		render(<TrialEvidence citations={[{ source: "Discussion", path: "", quote: "" }]} />);
		screen.getByText("Not quoted. The passage was withheld.");
	});

	it("names a passage of a run by its place, what changed there and who wrote it", () => {
		render(
			<RunEvidence
				place={{
					source: "scm.pull-request.diff",
					path: "src/a.ts",
					line: 2,
					quote: "a()",
					change: "added",
				}}
				author="Ada"
			/>,
		);
		screen.getByRole("figure", { name: /a\.ts.*Added · Written by Ada/u });
	});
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
	render(<EvidenceExcerpt state={{ status: "ready", piece }} />);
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
