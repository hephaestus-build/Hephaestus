import type {
	HostBoardReview,
	HostBoardReviewSummary,
	HostCaptureRequest,
	HostWorkflowChoice,
	HostWorkspace,
} from "./api/types.gen.ts";
import type { SelectionDocument } from "./capture.ts";
import type { Answer, HostSession, Problem } from "./host-session.ts";
import { isolated } from "./isolated.ts";
import type { StoredBoard } from "./messages.ts";
import type { PageExtent } from "./previewer.ts";

const BOARD_KIND = "figma.board";
/** The request for a review takes no more workflows (`HostBoardReviewRequestDTO.MAX_WORKFLOWS`). */
export const MAX_WORKFLOWS = 50;
const FAST_POLL_MS = 5000;
const SLOW_POLL_MS = 30_000;
const FAST_POLL_WINDOW_MS = 2 * 60_000;
const POLL_WINDOW_MS = 30 * 60_000;
const UNREACHABLE: Problem = { status: 0 };
const NOT_SENT =
	"Your selection changed before we sent it, so we sent nothing. Select Get feedback to send the new one.";

/** The calls of the host session that this flow makes. `undefined` means the session ended. */
export type ReviewSession = Pick<
	HostSession,
	"listWorkflows" | "submitBoard" | "requestReview" | "listReviews" | "readReview" | "deleteBoard"
>;

export interface Choice {
	value: string;
	label: string;
}

/** Feedback and badge labels come from the server. An action carries the nodes it selects. */
export type Line =
	| { tag: "button"; text: string; nodes: string[] }
	| { tag: "h3" | "h4" | "p" | "aside" | "small"; text: string }
	| { tag: "span"; kind: "outcome" | "severity"; code: string; text: string };

/** One review of the board: when it was asked for, and what came of it. */
export interface ReviewCard {
	reviewId: string;
	time: string;
	/** The newest review always shows its content. An earlier one shows it once the member opens it. */
	open: boolean;
	/** The feedback, or the server's words for a review without it. */
	lines: Line[];
	/** What the review found, and then its answer to each question. */
	checks: Line[];
}

export interface ReviewView {
	/** The section shows only while the account is connected. */
	visible: boolean;
	workspaces: Choice[];
	workspace: string;
	workflows: (Choice & { checked: boolean })[];
	canSubmit: boolean;
	/** The workspace and the workflows stay as they are while a submission or a review request is on its way. */
	locked: boolean;
	message: string;
	/** "Try again" for the review request of a stored version, or for the workflows. */
	retry: boolean;
	checkAgain: boolean;
	/** "Delete what I sent" shows once the board has a review, and asks the member again before it deletes. */
	deletion: "none" | "offered" | "asked";
	/** "Start fresh for this board" shows once the board has a review, and asks the member again. */
	fresh: "none" | "offered" | "asked";
	/** The name that the file had when its board got the key. The member must say first whether this is a copy. */
	copyOf: string | undefined;
	/** The selection, the workflows and "Get feedback" show only where a review can start. */
	form: boolean;
	/** What a screen reader hears when the status of the newest review changes. */
	announcement: string;
	reviews: ReviewCard[];
}

export interface PreviewToSend {
	document: SelectionDocument;
	tooLarge: boolean;
	/** How much of the page the document held when the preview was made. It is sent as it was then. */
	extent: PageExtent;
	/** The one section, frame or table that the preview was captured from, if the selection was exactly that. */
	root?: string;
}

interface Options {
	session: ReviewSession;
	render: (view: ReviewView) => void;
	/** Gives the open board its key, and answers the key that the board holds, or undefined if Figma refused. */
	claimBoard: () => Promise<string | undefined>;
	/**
	 * Gives the open board a new key, or keeps its key under the file's name of now, unless it no longer says what the
	 * member saw: its key, or the file's old name. The board is read again then.
	 */
	markBoard: (as: "fresh" | "renamed", seen: string) => void;
	/** Hephaestus started a review of work from this node, so the node can offer the way back to the panel. */
	reviewed: (node: string) => void;
	/** Reads the member's workspaces again, as the panel does after it connects. */
	reloadWorkspaces: () => void;
	now: () => number;
	wait: (delay: number, signal: AbortSignal) => Promise<void>;
	/** A fresh UUID for one intended submission. */
	newKey: () => string;
}

/** A random version 4 UUID from Web Crypto, which the panel has without `crypto.randomUUID`. */
export function newRequestKey(crypto: Pick<Crypto, "getRandomValues">) {
	const bytes = crypto.getRandomValues(new Uint8Array(16));
	const digits = [...bytes].map((byte) => byte.toString(16).padStart(2, "0")).join("");
	// Version 4 in the 13th digit, and the variant bits 10 in the 17th digit (RFC 9562).
	const variant = "89ab"[Number.parseInt(digits.charAt(16), 16) % 4] ?? "8";
	const hex = `${digits.slice(0, 12)}4${digits.slice(13, 16)}${variant}${digits.slice(17)}`;
	return [
		hex.slice(0, 8),
		hex.slice(8, 12),
		hex.slice(12, 16),
		hex.slice(16, 20),
		hex.slice(20),
	].join("-");
}

/** Base64 of the document's UTF-8 JSON, which is what Hephaestus stores. */
function encode(document: SelectionDocument) {
	const bytes = new TextEncoder().encode(JSON.stringify(document));
	let binary = "";
	for (let start = 0; start < bytes.length; start += 0x20_00) {
		binary += String.fromCodePoint(...bytes.subarray(start, start + 0x20_00));
	}
	return btoa(binary);
}

function waitText({ retryAfterMs }: Problem) {
	if (retryAfterMs === undefined) {
		return "Hephaestus asks you to wait. Try again in a little while.";
	}
	const seconds = Math.max(1, Math.ceil(retryAfterMs / 1000));
	const time =
		seconds > 120
			? `${Math.ceil(seconds / 60)} minutes`
			: `${seconds} ${seconds === 1 ? "second" : "seconds"}`;
	return `Hephaestus asks you to wait. Try again in ${time}.`;
}

/** Why Hephaestus refused a call, in its own words. A server fault has none for a member. */
const refusalText = ({ status, detail }: Problem, otherwise: string) =>
	status > 0 && status < 500 && detail !== undefined ? detail : otherwise;

/** The sentence for a refused submission. */
function submissionText(problem: Problem) {
	if (problem.slug === "not-sent") {
		return NOT_SENT;
	}
	if (problem.status === 0) {
		return "We could not reach Hephaestus. Select Get feedback to try again.";
	}
	return refusalText(
		problem,
		"Hephaestus could not store your board. Select Get feedback to try again.",
	);
}

function reviewRefusalText(problem: Problem) {
	// A limit says when to try again. A spent AI budget has no such time, and its detail says whom to ask.
	if (
		problem.status === 429 &&
		(problem.retryAfterMs !== undefined || problem.detail === undefined)
	) {
		return waitText(problem);
	}
	if (problem.status === 0) {
		return "We could not reach Hephaestus.";
	}
	return problem.detail ?? "Hephaestus did not start the review.";
}

const timeText = (time: Date | string) =>
	new Date(time).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });

function reviewCaption({ reference, createdAt }: HostBoardReviewSummary) {
	const time = timeText(createdAt);
	if (
		(reference.availability !== "AVAILABLE" && reference.availability !== "REMOVED") ||
		!("origin" in reference)
	) {
		return `Work unavailable · ${time}`;
	}
	const { origin, kind, noun, title, nativeLabel } = reference;
	const product =
		origin.provider === "FIGMA" && kind === BOARD_KIND ? "FigJam" : isolated(origin.name);
	const name = title ?? nativeLabel;
	return [
		`${product} ${isolated(noun.one)}`,
		name !== undefined && isolated(name),
		reference.availability === "REMOVED" && "Removed",
		time,
	]
		.filter(Boolean)
		.join(" · ");
}

type Check = HostBoardReview["checks"][number];
type Finding = HostBoardReview["findings"][number];

/** A cell is part of its table, not a node that Figma can select. Its id starts with the id of the table. */
const nodeOf = (elementId: string) => elementId.split("/", 1)[0] ?? elementId;

function citationLines(citations: Check["citations"]): Line[] {
	const nodes = new Set<string>();
	const groups = new Map<string, { count: number; shown: number; nodes: Set<string> }>();
	const entries = citations.map(({ elementId, label }) => {
		const name = label?.trim();
		const text = name !== undefined && name.length > 0 ? isolated(name) : "An unnamed element";
		const node = nodeOf(elementId);
		nodes.add(node);
		const group = groups.get(text) ?? { count: 0, shown: 0, nodes: new Set<string>() };
		group.count += 1;
		group.nodes.add(node);
		groups.set(text, group);
		return { text, node, group, named: Boolean(name) };
	});
	const lines = entries.map(({ text, node, group, named }): Line => {
		group.shown += 1;
		const name = group.count > 1 ? `${text} · ${group.shown} of ${group.count}` : text;
		const separate = group.nodes.size > 1 || (named && group.count === 1 && nodes.size > 1);
		return separate
			? { tag: "button", text: `Show ${name}`, nodes: [node] }
			: { tag: "small", text: name };
	});
	lines.push({ tag: "button", text: "Show in file", nodes: [...nodes] });
	return lines;
}

function citedLines(citations: Check["citations"]): Line[] {
	return citations.length === 0
		? []
		: [{ tag: "h4", text: "On the board" }, ...citationLines(citations)];
}

function checkLines({ question, outcome, answerText, explanation, citations }: Check): Line[] {
	const lines: Line[] = [
		{ tag: "h3", text: question },
		outcome === undefined
			? { tag: "p", text: answerText }
			: { tag: "span", kind: "outcome", code: outcome, text: answerText },
	];
	if (explanation !== undefined) {
		lines.push({ tag: "p", text: explanation });
	}
	return [...lines, ...citedLines(citations)];
}

/** A finding with its reason. Something good has no severity. */
function findingLines({
	severity,
	severityText,
	statement,
	explanation,
	citations,
}: Finding): Line[] {
	const lines: Line[] = [{ tag: "h3", text: statement }];
	if (severity !== undefined && severityText !== undefined) {
		lines.push({ tag: "span", kind: "severity", code: severity, text: severityText });
	}
	if (explanation !== undefined) {
		lines.push({ tag: "p", text: explanation });
	}
	return [...lines, ...citedLines(citations)];
}

/** The feedback, or the status of a review that has none. */
function feedbackLines(
	{ statusText, closed, feedback }: HostBoardReviewSummary,
	detail: HostBoardReview | undefined,
): Line[] {
	if (feedback !== undefined) {
		return [{ tag: "p", text: feedback.text }];
	}
	const lines: Line[] = [{ tag: "p", text: statusText }];
	// Only the server knows why a closed review shows no check: withheld, failed or cancelled.
	if (closed && detail?.checksText !== undefined) {
		lines.push({ tag: "p", text: detail.checksText });
	}
	return lines;
}

/** The answer of a call, or undefined when the signal or the session ended. Nothing says more then. */
async function ask<T>(signal: AbortSignal, call: () => Promise<Answer<T> | undefined>) {
	let answer: Answer<T> | undefined;
	try {
		answer = await call();
	} catch {
		answer = { ok: false, problem: UNREACHABLE };
	}
	return signal.aborted ? undefined : answer;
}

export function createReviewFlow({
	session,
	render,
	claimBoard,
	markBoard,
	reviewed,
	reloadWorkspaces,
	now,
	wait,
	newKey,
}: Options) {
	let workspaces: readonly HostWorkspace[] | undefined;
	let workspace: HostWorkspace | undefined;
	/** The member chose the workspace, so the panel no longer looks for the one that knows the board. */
	let picked = false;
	const pickedMeanwhile = () => picked;
	/** The key that the open board holds. A board without one was never sent. */
	let board: string | undefined;
	/** The file has another name than when its board got the key. Nothing of that key is known here. */
	let copyOf: string | undefined;
	/** The member said what the board is, and Figma has not answered yet. */
	let marking = false;
	let offered: readonly HostWorkflowChoice[] = [];
	/** The workspace answered that it has no workflow for a board. */
	let noWorkflow = false;
	const chosen = new Set<string>();
	let preview: PreviewToSend | undefined;
	/** What came of the member's own act. */
	let message = "";
	/** What came of reading the board. It never hides the other one. */
	let reading = "";
	/** A submission, a review request or a deletion is on its way. */
	let busy = false;
	let retry:
		| { kind: "review"; versionId: string; workflows: string[]; root: string | undefined }
		| { kind: "workflows" }
		| undefined;
	/** The question that waits for the member's second word. */
	let asked: "delete" | "fresh" | undefined;
	let reviews: readonly HostBoardReviewSummary[] = [];
	const details = new Map<string, HostBoardReview>();
	const opened = new Set<string>();
	/** The panel stopped reading a board whose newest review can still change. */
	let paused = false;
	/**
	 * One per intended submission. A retry of the same document, extent, workspace and board keeps it, also after the
	 * member connects again: the reply can be lost together with the session.
	 */
	let attempt: { key: string; fingerprint: string } | undefined;
	/** Cancels a submission that is not sent yet once the preview is no longer the one the member approved. */
	let approved = new AbortController();
	/** Ends with the connection. */
	let connection = new AbortController();
	/** Ends with the chosen workspace. */
	let place = new AbortController();
	/** Ends with the workspace or the board: an answer about another board shows nothing. */
	let here = new AbortController();
	let watching: AbortController | undefined;

	function cards(): ReviewCard[] {
		return reviews.map((review, index) => {
			const detail = details.get(review.reviewId);
			const open = index === 0 || opened.has(review.reviewId);
			return {
				reviewId: review.reviewId,
				time: reviewCaption(review),
				open,
				lines: open ? feedbackLines(review, detail) : [],
				checks: open
					? [
							...(detail?.findings ?? []).flatMap(findingLines),
							...(detail?.checks ?? []).flatMap(checkLines),
							...(detail?.notReadText === undefined
								? []
								: [{ tag: "p", text: detail.notReadText } satisfies Line]),
						]
					: [],
			};
		});
	}

	/** Why no review can start in this workspace, or nothing. */
	function blocker() {
		if (workspace?.boardReviews === false) {
			return "This workspace takes no boards.";
		}
		if (!noWorkflow) {
			return "";
		}
		return workspace?.managesPractices === true
			? "This workspace has no workflow that reviews a board. Open a practice in Learning to check boards against it."
			: "This workspace has no workflow that reviews a board.";
	}

	function canSubmit() {
		return (
			workspace?.boardReviews === true &&
			copyOf === undefined &&
			preview !== undefined &&
			!preview.tooLarge &&
			chosen.size > 0 &&
			chosen.size <= MAX_WORKFLOWS &&
			!busy
		);
	}

	function view(): ReviewView {
		const blocked = copyOf === undefined ? blocker() : "";
		return {
			visible: workspaces !== undefined,
			workspaces: [
				...(workspace === undefined ? [{ value: "", label: "Choose a workspace" }] : []),
				...(workspaces ?? []).map(({ slug, name }) => ({ value: slug, label: isolated(name) })),
			],
			workspace: workspace?.slug ?? "",
			workflows: offered.map(({ key, name }) => ({
				value: key,
				label: name,
				checked: chosen.has(key),
			})),
			canSubmit: canSubmit(),
			locked: busy,
			message: [message, reading, blocked].filter((text) => text !== "").join(" "),
			retry: retry !== undefined && !busy,
			checkAgain: paused,
			deletion: confirmation("delete"),
			fresh: confirmation("fresh"),
			copyOf: copyOf === undefined ? undefined : isolated(copyOf),
			form: copyOf === undefined && blocked === "",
			announcement: reviews[0]?.statusText ?? "",
			reviews: cards(),
		};
	}

	function confirmation(act: "delete" | "fresh") {
		// A copy can be stored without a review, when Hephaestus refused the request for one.
		const has =
			act === "delete" ? board !== undefined && workspace !== undefined : reviews.length > 0;
		if (busy || !has) {
			return "none" as const;
		}
		return asked === act ? ("asked" as const) : ("offered" as const);
	}

	function emit() {
		render(view());
	}

	/** Another board, or another workspace: nothing read for the old one may show again. */
	function leaveBoard() {
		here.abort();
		here = new AbortController();
		watching = undefined;
		reviews = [];
		details.clear();
		opened.clear();
		paused = false;
		asked = undefined;
		message = "";
		reading = "";
		if (retry?.kind === "review") {
			retry = undefined;
		}
	}

	function leaveWorkspace() {
		place.abort();
		place = new AbortController();
		leaveBoard();
		workspace = undefined;
		offered = [];
		noWorkflow = false;
		chosen.clear();
		retry = undefined;
	}

	/** Says that the workspace is gone and reads the member's workspaces again. The member chooses the next one. */
	function workspaceGone({ name }: HostWorkspace) {
		leaveWorkspace();
		picked = true;
		message = `Hephaestus no longer lists ${isolated(name)} for you.`;
		emit();
		reloadWorkspaces();
	}

	async function loadWorkflows(from: HostWorkspace) {
		const answer = await ask(place.signal, async () => session.listWorkflows(from.slug));
		if (answer === undefined) {
			return;
		}
		if (answer.ok) {
			offered = answer.value;
			for (const { key } of offered.slice(0, MAX_WORKFLOWS)) {
				chosen.add(key);
			}
			noWorkflow = offered.length === 0;
		} else if (answer.problem.slug === "unknown-workspace") {
			workspaceGone(from);
			return;
		} else {
			retry = { kind: "workflows" };
			message = "We could not read the workflows of this workspace.";
		}
		emit();
	}

	/** Reads the checks of a review that the member sees. Without an answer, the panel shows it without them. */
	async function readDetail(
		from: HostWorkspace,
		key: string,
		reviewId: string,
		signal: AbortSignal,
	) {
		const answer = await ask(signal, async () => session.readReview(from.slug, key, reviewId));
		if (answer?.ok === true) {
			details.set(reviewId, answer.value);
			emit();
		} else if (answer !== undefined && answer.problem.status !== 404) {
			paused = true;
			emit();
		}
	}

	function takeReviews(next: readonly HostBoardReviewSummary[]) {
		const before = new Map(reviews.map((review) => [review.reviewId, JSON.stringify(review)]));
		reviews = next;
		for (const reviewId of details.keys()) {
			const current = next.find((review) => review.reviewId === reviewId);
			if (current === undefined || before.get(reviewId) !== JSON.stringify(current)) {
				details.delete(reviewId);
			}
		}
	}

	/**
	 * One read of the board, and how long to wait before the next one. `undefined` ends the reading: the newest review
	 * has closed, or the member cannot read the board.
	 */
	async function readBoard(
		from: HostWorkspace,
		key: string,
		signal: AbortSignal,
	): Promise<number | undefined> {
		const answer = await ask(signal, async () => session.listReviews(from.slug, key));
		if (answer === undefined) {
			return undefined;
		}
		if (!answer.ok) {
			const { problem } = answer;
			if (problem.slug === "unknown-workspace") {
				workspaceGone(from);
				return undefined;
			}
			reading =
				problem.status === 429
					? waitText(problem)
					: "We could not read the feedback on this board just now. We will try again.";
			emit();
			return problem.retryAfterMs ?? 0;
		}
		reading = "";
		takeReviews(answer.value);
		emit();
		const missing = reviews.filter(
			({ reviewId }, index) => (index === 0 || opened.has(reviewId)) && !details.has(reviewId),
		);
		for (const { reviewId } of missing) {
			await readDetail(from, key, reviewId, signal);
		}
		return signal.aborted || reviews[0]?.closed !== false ? undefined : 0;
	}

	/** Reads the board now, and again until its newest review closed or the window ends. Resolves after the first read. */
	async function watch() {
		watching?.abort();
		const from = workspace;
		const key = board;
		if (from === undefined || key === undefined) {
			return;
		}
		watching = new AbortController();
		const signal = AbortSignal.any([here.signal, watching.signal]);
		const startedAt = now();
		paused = false;
		let extra = await readBoard(from, key, signal);
		if (extra === undefined) {
			return;
		}
		void (async () => {
			for (;;) {
				const elapsed = now() - startedAt;
				if (elapsed >= POLL_WINDOW_MS) {
					paused = true;
					emit();
					return;
				}
				await wait(
					Math.max(elapsed < FAST_POLL_WINDOW_MS ? FAST_POLL_MS : SLOW_POLL_MS, extra),
					signal,
				);
				if (signal.aborted) {
					return;
				}
				extra = await readBoard(from, key, signal);
				if (extra === undefined) {
					return;
				}
			}
		})();
	}

	function enter(next: HostWorkspace) {
		leaveWorkspace();
		workspace = next;
		emit();
		void loadWorkflows(next);
		void watch();
	}

	/**
	 * Chooses the only workspace, or the one that has reviews of the board. A key is known only in the workspace that the
	 * board went to, and every other workspace answers with an empty list. The member's own choice wins.
	 */
	async function findWorkspace() {
		const all = workspaces ?? [];
		const [only] = all;
		if (!picked && all.length === 1 && only !== undefined && workspace === undefined) {
			enter(only);
			return;
		}
		const key = board;
		if (!picked && all.length > 1 && key !== undefined) {
			const { signal } = here;
			for (const next of all) {
				const answer = await ask(signal, async () => session.listReviews(next.slug, key));
				if (answer === undefined || pickedMeanwhile()) {
					return;
				}
				if (answer.ok && answer.value.length > 0) {
					if (next.slug !== workspace?.slug) {
						enter(next);
						return;
					}
					break;
				}
			}
		}
		await watch();
	}

	/** Ends an act. The board that it was for may not be the open one any more: then it says nothing about it. */
	function finish(own: AbortSignal, text: string) {
		busy = false;
		if (!own.aborted) {
			message = text;
		}
		emit();
	}

	async function startReview(
		from: HostWorkspace,
		{ versionId, workflows, root }: Omit<Extract<typeof retry, { kind: "review" }>, "kind">,
		own: AbortSignal,
	) {
		if (!own.aborted) {
			message = "Asking for feedback…";
			retry = undefined;
		}
		emit();
		const answer = await ask(connection.signal, async () =>
			session.requestReview(from.slug, { versionId, workflows }),
		);
		if (answer === undefined) {
			finish(own, "");
			return;
		}
		if (answer.ok) {
			if (root !== undefined) {
				reviewed(root);
			}
			finish(own, "");
			if (!own.aborted) {
				await watch();
			}
			return;
		}
		if (answer.problem.slug === "unknown-workspace") {
			busy = false;
			workspaceGone(from);
			return;
		}
		if (!own.aborted) {
			retry = { kind: "review", versionId, workflows, root };
		}
		finish(own, `${reviewRefusalText(answer.problem)} Select Try again to ask for feedback.`);
	}

	async function submit() {
		const from = workspace;
		const sending = preview;
		if (!canSubmit() || from === undefined || sending === undefined) {
			return;
		}
		const workflows = [...chosen];
		const own = here.signal;
		const { signal } = approved;
		busy = true;
		retry = undefined;
		asked = undefined;
		message = "Sending your board…";
		emit();
		const known = board;
		const key = await claimBoard();
		if (connection.signal.aborted) {
			return;
		}
		if (signal.aborted) {
			finish(own, NOT_SENT);
			return;
		}
		if (key === undefined) {
			finish(own, "Figma did not let Hephaestus mark this board, so we sent nothing.");
			return;
		}
		if (known !== undefined && key !== known) {
			// Another person started the board fresh, and Figma tells the panel nothing about that.
			busy = false;
			leaveBoard();
			board = key;
			message = NOT_SENT;
			emit();
			await watch();
			return;
		}
		board = key;
		const document = encode(sending.document);
		const { extent, root } = sending;
		const fingerprint = JSON.stringify([from.slug, key, document, extent]);
		if (attempt?.fingerprint !== fingerprint) {
			attempt = { key: newKey(), fingerprint };
		}
		const body: HostCaptureRequest = {
			requestKey: attempt.key,
			kind: BOARD_KIND,
			normalizer: sending.document.normalizer,
			document,
			sourceKey: key,
			extent,
		};
		const answer = await ask(connection.signal, async () =>
			session.submitBoard(from.slug, body, signal),
		);
		if (answer === undefined) {
			finish(own, "");
			return;
		}
		if (answer.ok) {
			attempt = undefined;
			await startReview(from, { versionId: answer.value.versionId, workflows, root }, own);
			return;
		}
		const { problem } = answer;
		if (problem.slug === "unknown-workspace") {
			busy = false;
			workspaceGone(from);
			return;
		}
		if (problem.slug === "request-key-reused") {
			attempt = undefined;
		}
		finish(own, problem.status === 429 ? waitText(problem) : submissionText(problem));
	}

	return {
		view,

		/** The member's workspaces, or `undefined` once the connection ends. */
		setWorkspaces(next: readonly HostWorkspace[] | undefined) {
			workspaces = next;
			if (next === undefined) {
				connection.abort();
				connection = new AbortController();
				leaveWorkspace();
				picked = false;
				busy = false;
				emit();
				return;
			}
			const current = next.find(({ slug }) => slug === workspace?.slug);
			if (current !== undefined) {
				workspace = current;
				emit();
				return;
			}
			if (workspace !== undefined) {
				// The member chooses the next one. Never moves their work to the one that is left.
				const { name } = workspace;
				leaveWorkspace();
				picked = true;
				message = `Hephaestus no longer lists ${isolated(name)} for you.`;
			}
			emit();
			void findWorkspace();
		},

		/** The open board, or `undefined` for one that was never sent. */
		setBoard(open: StoredBoard) {
			const next = open !== undefined && "key" in open ? open.key : undefined;
			const name = open !== undefined && "copyOf" in open ? open.copyOf : undefined;
			const refused = marking;
			marking = false;
			if (next === board && name === copyOf) {
				if (refused) {
					message = "Figma did not let Hephaestus mark this board.";
					emit();
				}
				return;
			}
			leaveBoard();
			board = next;
			copyOf = name;
			emit();
			if (workspaces !== undefined) {
				void findWorkspace();
			}
		},

		chooseWorkspace(value: string) {
			const next = workspaces?.find(({ slug }) => slug === value);
			if (!busy && next !== undefined && next.slug !== workspace?.slug) {
				picked = true;
				enter(next);
			}
		},

		chooseWorkflow(value: string, checked: boolean) {
			const chosenOne = offered.find(({ key }) => key === value);
			if (!busy && chosenOne !== undefined) {
				if (checked) {
					chosen.add(chosenOne.key);
				} else {
					chosen.delete(chosenOne.key);
				}
			}
			emit();
		},

		/** What the member sees in the preview now, or `undefined` while it is stale or not shown. */
		setPreview(next: PreviewToSend | undefined) {
			approved.abort();
			approved = new AbortController();
			preview = next;
			emit();
		},

		submit,

		/** "Try again": the review request of a stored version, or the read of the workflows. */
		async retry() {
			const from = workspace;
			if (busy || from === undefined || retry === undefined) {
				return;
			}
			if (retry.kind === "workflows") {
				retry = undefined;
				message = "";
				emit();
				await loadWorkflows(from);
				return;
			}
			busy = true;
			await startReview(from, retry, here.signal);
		},

		/** The member opened or closed an earlier review. */
		async showReview(reviewId: string, open: boolean) {
			if (open === opened.has(reviewId)) {
				return;
			}
			if (!open) {
				opened.delete(reviewId);
				emit();
				return;
			}
			opened.add(reviewId);
			emit();
			if (workspace !== undefined && board !== undefined && !details.has(reviewId)) {
				await readDetail(workspace, board, reviewId, here.signal);
			}
		},

		async checkAgain() {
			await watch();
			emit();
		},

		/** Asks the member again before the act, or takes the question back. */
		askAgain(act: "delete" | "fresh" | undefined) {
			asked = act;
			emit();
		},

		/** The member's answer about a file with another name, or the second word on "Start fresh for this board". */
		answerBoard(as: "fresh" | "renamed") {
			const seen = copyOf ?? (as === "fresh" && asked === "fresh" ? board : undefined);
			if (seen === undefined) {
				return;
			}
			asked = undefined;
			marking = true;
			message = "";
			emit();
			markBoard(as, seen);
		},

		/** Deletes what this member sent from the board, with the reviews and the feedback of it. */
		async deleteSent() {
			const from = workspace;
			const key = board;
			if (busy || asked !== "delete" || from === undefined || key === undefined) {
				return;
			}
			const own = here.signal;
			busy = true;
			asked = undefined;
			retry = undefined;
			message = "Deleting…";
			emit();
			const answer = await ask(connection.signal, async () => session.deleteBoard(key));
			if (answer === undefined) {
				finish(own, "");
				return;
			}
			if (!answer.ok) {
				finish(
					own,
					answer.problem.status === 429
						? waitText(answer.problem)
						: refusalText(answer.problem, "Hephaestus could not delete what you sent. Try again."),
				);
				return;
			}
			finish(own, "What you sent from this board is deleted.");
			if (!own.aborted) {
				await watch();
			}
		},
	};
}
