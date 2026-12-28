import type {
	HostLatestReview,
	HostReview,
	HostSubmitRequest,
	HostTeam,
	HostTeamItem,
} from "./api/types.gen.ts";
import type { SelectionDocument } from "./capture.ts";
import type { Answer, HostSession, Problem } from "./host-session.ts";
import { isolated } from "./isolated.ts";
import type { PageExtent } from "./previewer.ts";

export const NEW_WORK = "new";
const BOARD_KIND = "team.board";
const FAST_POLL_MS = 5000;
const SLOW_POLL_MS = 30_000;
const FAST_POLL_WINDOW_MS = 2 * 60_000;
const POLL_WINDOW_MS = 30 * 60_000;
const READING_ITEMS = "Reading the work of this team…";
const UNREACHABLE: Problem = { status: 0 };

type TeamRef = Pick<HostTeam, "teamId" | "workspaceSlug">;

/** The calls of the host session that this flow makes. `undefined` means the session ended. */
export type ReviewSession = Pick<
	HostSession,
	"getTeam" | "submitVersion" | "requestReview" | "readReview" | "findSourceReview"
>;

export interface Choice {
	value: string;
	label: string;
}

/** The server supplies the words. Only badges also need a machine code. */
export type Line =
	| { tag: "button"; text: "Show in file"; nodes: string[] }
	| { tag: "h2" | "h3" | "h4" | "p" | "aside" | "small" | "footer"; text: string }
	| { tag: "span"; kind: "outcome" | "severity"; code: string; text: string };

export interface ReviewView {
	/** The section shows only while the account is connected. */
	visible: boolean;
	teams: Choice[];
	team: string;
	targets: Choice[];
	target: string;
	destination: string;
	canSubmit: boolean;
	/** The team and the target stay as they are while a submission or a review request is on its way. */
	locked: boolean;
	message: string;
	/** "Try again" for the review request of a stored version, or for the item read. */
	retry: boolean;
	latest: boolean;
	checkAgain: boolean;
	/** What a screen reader hears when the status of the open review changes. */
	announcement: string;
	result: Line[];
}

export interface PreviewToSend {
	document: SelectionDocument;
	tooLarge: boolean;
	/** How much of the page the document held when the preview was made. It is sent as it was then. */
	extent: PageExtent;
	/** The one section, frame or table that the preview was captured from, if the selection was exactly that. */
	root?: string;
}

/** A review that exists now, for the node that the preview came from, and the key that the submission carried. */
export interface ReviewedNode {
	node: string;
	source: string;
}

interface Options {
	session: ReviewSession;
	render: (view: ReviewView) => void;
	/** Tells that Hephaestus started a review of work from a node, so the file can offer the way back to its feedback. */
	reviewed: (report: ReviewedNode) => void;
	/** Reads the member's teams again, as the panel does after it connects. */
	reloadTeams: () => void;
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

const teamValue = ({ workspaceSlug, teamId }: TeamRef) => JSON.stringify([workspaceSlug, teamId]);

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

/** The sentence for a refused submission. Raw error text never reaches the panel. */
function submissionText({ status, slug }: Problem) {
	switch (slug ?? "") {
		case "request-key-reused": {
			return "An earlier attempt stored different work under this request. Select Get feedback to send this preview.";
		}
		case "retention-ended": {
			return "This workspace keeps no new team work, so Hephaestus did not store this preview.";
		}
		case "submission-busy": {
			return "Another change holds this team right now. Select Get feedback to try again in a moment.";
		}
		case "unsupported-kind": {
			return "Hephaestus cannot read this kind of work from Figma yet.";
		}
		case "not-sent": {
			return "Your preview changed before we sent it, so we sent nothing. Select Get feedback to send the new one.";
		}
		case "document-refused": {
			return "Hephaestus could not read this preview. Select less and try again.";
		}
		default: {
			return status === 0
				? "We could not reach Hephaestus. Select Get feedback to try again."
				: "Hephaestus could not store this preview. Select Get feedback to try again.";
		}
	}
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

interface SubmittedNodes {
	versionId: string;
	nodes: Map<string, string>;
}

/**
 * The heading of a review. `found` is when the review was asked for, for a review that the file's button found. A copy
 * of the node can hold the same key, so that heading names the reviewed work and never says that it is this node's.
 */
const reviewHeading = (title: string, sequence: number, found: string | undefined) =>
	found === undefined
		? `Review of ${title}, version ${sequence}`
		: `Latest review of ${title}, ${timeText(found)}`;

function resultLines(
	review: HostReview,
	title: string,
	submitted: SubmittedNodes | undefined,
	found: string | undefined,
): Line[] {
	const lines: Line[] = [
		{ tag: "h2", text: reviewHeading(title, review.sequence, found) },
		{ tag: "p", text: review.statusText },
		{ tag: "p", text: review.audienceText },
	];
	if (!review.evidenceAvailable) {
		if (review.evidenceText !== undefined) {
			lines.push({ tag: "p", text: review.evidenceText });
		}
		return lines;
	}
	// Only the server knows why a review shows no observation: still running, withheld, failed or cancelled.
	if (review.observations.length === 0 && review.observationsText !== undefined) {
		lines.push({ tag: "p", text: review.observationsText });
	}
	for (const observation of review.observations) {
		lines.push(
			{ tag: "h3", text: observation.practiceName },
			{ tag: "span", kind: "outcome", code: observation.outcome, text: observation.outcomeText },
		);
		const texts = [observation.summary, observation.notReadText].filter(
			(text) => text !== undefined,
		);
		lines.push(...texts.map((text) => ({ tag: "p" as const, text })));
		if (observation.citations.length > 0) {
			lines.push({ tag: "h4", text: "Cited in the work" });
		}
		const nodes = new Set<string>();
		for (const { snapshotId, label, elementId, versionId } of observation.citations) {
			if (
				snapshotId !== undefined &&
				versionId === review.versionId &&
				submitted?.versionId === versionId
			) {
				const node = submitted.nodes.get(elementId);
				if (node !== undefined) {
					nodes.add(node);
				}
			}
			lines.push({
				tag: "small",
				text: snapshotId === undefined ? "No longer available" : (label ?? "An unnamed element"),
			});
		}
		if (nodes.size > 0) {
			lines.push({ tag: "button", text: "Show in file", nodes: [...nodes] });
		}
		for (const { severity, severityText, summary } of observation.problems) {
			lines.push({ tag: "span", kind: "severity", code: severity, text: severityText });
			if (summary !== undefined) {
				lines.push({ tag: "aside", text: summary });
			}
		}
	}
	if (review.observations.length > 0) {
		lines.push({
			tag: "footer",
			text: "This panel shows the newest observations. The review page of your team in Hephaestus shows all of them.",
		});
	}
	return lines;
}

const titleOf = (item: HostTeamItem | undefined) =>
	item?.title === undefined ? "Untitled work" : isolated(item.title);

const timeText = (time: string) =>
	new Date(time).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });

/** The time tells items with the same title apart. The panel sends no title. */
function itemLabel(item: HostTeamItem) {
	return `New version of ${titleOf(item)} (version ${item.newestSequence}, ${timeText(item.newestSubmittedAt)})`;
}

export function createReviewFlow({
	session,
	render,
	reviewed,
	reloadTeams,
	now,
	wait,
	newKey,
}: Options) {
	let teams: readonly HostTeam[] | undefined;
	let team: HostTeam | undefined;
	let items: HostTeamItem[] = [];
	/** `NEW_WORK`, the id of an item, or empty after the chosen item is gone: the member then chooses again. */
	let target = NEW_WORK;
	let preview: PreviewToSend | undefined;
	// Node ids repeat across files. Only a version submitted in this panel identifies this file.
	let submitted: SubmittedNodes | undefined;
	let message = "";
	/** A submission or a review request is on its way. */
	let busy = false;
	/** The items are not read yet, so the member cannot see yet that their work is one of them. */
	let reading = false;
	/** The sentence about a team that Hephaestus no longer lists. It stays when the new team list arrives. */
	let gone = "";
	let retry:
		| { kind: "review"; versionId: string; sequence: number; mark: ReviewedNode | undefined }
		| { kind: "items" }
		| undefined;
	/** `found` is when the review was asked for, if the file's button found it. */
	let open: { reviewId: string; review?: HostReview; found?: string } | undefined;
	/**
	 * One per intended submission, with the source key that it offers for a new version. A retry of the same document,
	 * extent, team and target keeps both, also after the member connects again: the reply can be lost together with the
	 * session.
	 */
	let attempt: { key: string; source: string; fingerprint: string } | undefined;
	/** Cancels a submission that is not sent yet once the preview is no longer the one the member approved. */
	let approved = new AbortController();
	/** Ends everything started for the current team: requests that answer after it ended are ignored. */
	let scope = new AbortController();
	let watching: AbortController | undefined;

	const chosenItem = () => items.find(({ itemId }) => String(itemId) === target);
	// A closed review does not reopen, so the panel stops reading it.
	const canCheckAgain = () => open !== undefined && open.review?.closed !== true;

	/** The source key of the node whose relaunch button opened the panel. It waits for the member's teams. */
	let wanted: string | undefined;
	/** Counts the member's actions. A relaunch opens what it found only if the member did nothing meanwhile. */
	let acted = 0;

	function view(): ReviewView {
		const ready = team !== undefined && preview !== undefined && !preview.tooLarge;
		const targetKnown = target === NEW_WORK || chosenItem() !== undefined;
		const shown = open?.review;
		let destination = "Choose a team to send this preview to.";
		if (team !== undefined) {
			destination = `Get feedback sends this preview to ${isolated(team.teamName)}. Only current members of the team can see it.`;
			if (!targetKnown) {
				destination += " Choose where the work goes first.";
			}
		}
		return {
			visible: teams !== undefined,
			teams: [
				...(team === undefined ? [{ value: "", label: "Choose a team" }] : []),
				...(teams ?? []).map((entry) => ({
					value: teamValue(entry),
					label: `${isolated(entry.teamName)} (${isolated(entry.workspaceName)})`,
				})),
			],
			team: team === undefined ? "" : teamValue(team),
			targets: [
				...(target === "" ? [{ value: "", label: "Choose where the work goes" }] : []),
				{ value: NEW_WORK, label: "New work" },
				...items.map((item) => ({ value: String(item.itemId), label: itemLabel(item) })),
			],
			target,
			destination,
			canSubmit: ready && targetKnown && !busy && !reading,
			locked: busy,
			message,
			retry: retry !== undefined,
			latest: !busy && chosenItem()?.latestReview !== undefined,
			checkAgain: canCheckAgain(),
			announcement: shown?.statusText ?? "",
			result:
				shown === undefined
					? []
					: resultLines(
							shown,
							titleOf(items.find(({ itemId }) => itemId === shown.itemId)),
							submitted,
							open?.found,
						),
		};
	}

	function emit() {
		render(view());
	}

	function stopWatching() {
		watching?.abort();
		watching = undefined;
	}

	/** A team change or a sign-out: nothing started for the old team may show again. */
	function endScope() {
		submitted = undefined;
		scope.abort();
		scope = new AbortController();
		stopWatching();
		items = [];
		target = NEW_WORK;
		message = "";
		busy = false;
		reading = false;
		gone = "";
		retry = undefined;
		open = undefined;
	}

	/** Says that the team is gone and reads the member's teams again. The member chooses the next team. */
	function teamGone(name: string, stored = "") {
		if (gone === "") {
			gone = `${stored}Hephaestus no longer lists ${isolated(name)} for you.`;
			reloadTeams();
		}
		retry = undefined;
		message = gone;
		emit();
	}

	/** The answer of a call, or undefined when the scope ended or the session did. Nothing says more then. */
	async function ask<T>(signal: AbortSignal, call: () => Promise<Answer<T> | undefined>) {
		let answer: Answer<T> | undefined;
		try {
			answer = await call();
		} catch {
			answer = { ok: false, problem: UNREACHABLE };
		}
		if (signal.aborted) {
			return;
		}
		if (answer === undefined) {
			busy = false;
			reading = false;
			emit();
		}
		return answer;
	}

	/**
	 * Reads the team's items, and answers whether it could. A quiet read only refreshes them and leaves the message
	 * alone. The other read holds the submission back until the member can see the items.
	 */
	async function loadItems(quiet = false) {
		const { signal } = scope;
		const chosen = team;
		if (chosen === undefined) {
			return false;
		}
		if (!quiet) {
			reading = true;
			retry = undefined;
			message = READING_ITEMS;
			emit();
		}
		const answer = await ask(signal, async () => session.getTeam(chosen));
		if (answer === undefined) {
			return false;
		}
		// A relaunch reads the team in parallel and opens a review: its message is not this read's to clear.
		const own = message === READING_ITEMS;
		if (!quiet) {
			reading = false;
			if (own) {
				message = "";
			}
		}
		if (answer.ok) {
			items = answer.value.items.filter(({ kind }) => kind === BOARD_KIND);
			if (!quiet && target === NEW_WORK && items.length > 0) {
				// A team with earlier work: the member says whether this is new work or a new version of it.
				target = "";
			} else if (target !== NEW_WORK && chosenItem() === undefined) {
				// Never moves the work to another place than the one the member chose.
				target = "";
			}
		} else if (answer.problem.slug === "unknown-team") {
			teamGone(chosen.teamName);
		} else if (!quiet && own) {
			retry = { kind: "items" };
			message = "We could not read the work of this team. Select Try again, or send new work.";
		}
		emit();
		return answer.ok;
	}

	function selectTeam(next: HostTeam) {
		endScope();
		team = next;
		emit();
		void loadItems();
	}

	/**
	 * Asks Hephaestus for the latest feedback of the item that the node's key went to, then takes the member's own
	 * steps: choose the team, choose the item, then open the review. Hephaestus finds a key only in the team that its
	 * submission went to, so the panel asks the member's teams in turn. Each answers the same for no review and for one
	 * that the member may not read, so without one the panel stays on the selection and says nothing.
	 */
	async function openWanted() {
		const source = wanted;
		if (source === undefined || teams === undefined) {
			return;
		}
		wanted = undefined;
		if (busy) {
			return;
		}
		// A team that the member chooses meanwhile ends the scope, so their choice wins. A sign-out ends it too.
		const { signal } = scope;
		const turn = acted;
		for (const next of teams) {
			const answer = await ask(signal, async () => session.findSourceReview(next, source));
			if (answer === undefined) {
				return;
			}
			const latest = answer.ok ? answer.value.latest : undefined;
			if (latest !== undefined) {
				await openFound(next, latest, turn);
				return;
			}
		}
	}

	async function openFound(next: HostTeam, latest: HostLatestReview, turn: number) {
		// What the member chose, opened or sent meanwhile stays, even a send that was refused.
		if (acted !== turn) {
			return;
		}
		const same = team !== undefined && teamValue(team) === teamValue(next);
		if (!same) {
			endScope();
			team = next;
			emit();
		}
		if (!(await loadItems(same))) {
			return;
		}
		// The read is quiet, so the member can act meanwhile.
		if (acted !== turn) {
			return;
		}
		if (items.some(({ itemId }) => itemId === latest.itemId)) {
			target = String(latest.itemId);
			await openReview(next, latest.reviewId, latest.requestedAt);
		}
	}

	/**
	 * One read of the open review, and how long to wait before the next one. `undefined` ends the polling: the review
	 * has closed, or the member can no longer read it.
	 */
	async function readOnce(
		chosen: HostTeam,
		reviewId: string,
		signal: AbortSignal,
	): Promise<number | undefined> {
		const answer = await ask(signal, async () => session.readReview(chosen, reviewId));
		if (answer === undefined) {
			return;
		}
		if (answer.ok) {
			message = "";
			if (open?.reviewId === reviewId) {
				open.review = answer.value;
			}
			emit();
			return answer.value.closed ? undefined : 0;
		}
		const { problem } = answer;
		if (problem.status === 429) {
			message = waitText(problem);
			emit();
			return problem.retryAfterMs ?? 0;
		}
		if (problem.status === 0 || problem.status >= 500) {
			message = "We could not read the review just now. We will try again.";
			emit();
			return 0;
		}
		// The member can no longer read this review, so the panel keeps no copy of it.
		open = undefined;
		if (problem.slug === "unknown-team") {
			teamGone(chosen.teamName);
		} else {
			message = "This review is no longer available here.";
			emit();
		}
		return undefined;
	}

	/** Shows the review at once, then reads it again until the window ends. Resolves after the first read. */
	async function openReview(chosen: HostTeam, reviewId: string, found?: string) {
		stopWatching();
		const own = new AbortController();
		watching = own;
		const signal = AbortSignal.any([scope.signal, own.signal]);
		const startedAt = now();
		// Reading the same review again keeps what it shows until the answer arrives.
		open =
			open?.reviewId === reviewId ? open : { reviewId, ...(found === undefined ? {} : { found }) };
		message = "Reading the review…";
		emit();
		let extra = await readOnce(chosen, reviewId, signal);
		if (extra === undefined) {
			return;
		}
		void (async () => {
			for (;;) {
				const elapsed = now() - startedAt;
				if (elapsed >= POLL_WINDOW_MS) {
					message = "This review may still change. Select Check again to read it again.";
					emit();
					return;
				}
				const delay = elapsed < FAST_POLL_WINDOW_MS ? FAST_POLL_MS : SLOW_POLL_MS;
				await wait(Math.max(delay, extra), signal);
				if (signal.aborted) {
					return;
				}
				extra = await readOnce(chosen, reviewId, signal);
				if (extra === undefined) {
					return;
				}
			}
		})();
	}

	async function startReview(
		chosen: HostTeam,
		versionId: string,
		sequence: number,
		mark: ReviewedNode | undefined,
	) {
		const { signal } = scope;
		message = "Asking Hephaestus for the review…";
		retry = undefined;
		emit();
		const answer = await ask(signal, async () => session.requestReview(chosen, versionId));
		if (answer === undefined) {
			return;
		}
		busy = false;
		if (answer.ok) {
			if (mark !== undefined) {
				reviewed(mark);
			}
			await openReview(chosen, answer.value.reviewId);
			return;
		}
		const stored = `Your work is stored as version ${sequence}. `;
		if (answer.problem.slug === "unknown-team") {
			teamGone(chosen.teamName, stored);
			return;
		}
		retry = { kind: "review", versionId, sequence, mark };
		message = `${stored}${reviewRefusalText(answer.problem)} Select Try again to ask for the review.`;
		emit();
	}

	/** The keys of this intended submission. Only one section, frame or table can keep a source key. */
	function intend(chosen: HostTeam, document: string, { extent, root }: PreviewToSend) {
		const fingerprint = JSON.stringify([teamValue(chosen), target, document, extent]);
		if (attempt?.fingerprint !== fingerprint) {
			attempt = { key: newKey(), source: newKey(), fingerprint };
		}
		return { key: attempt.key, source: root === undefined ? undefined : attempt.source };
	}

	async function submit() {
		acted += 1;
		const chosen = team;
		const sending = preview;
		if (!view().canSubmit || chosen === undefined || sending === undefined) {
			return;
		}
		const { signal } = scope;
		const itemsMissing = retry?.kind === "items";
		stopWatching();
		open = undefined;
		retry = undefined;
		gone = "";
		busy = true;
		approved = new AbortController();
		const cancel = AbortSignal.any([signal, approved.signal]);
		message = "Sending your preview to Hephaestus…";
		emit();
		const document = encode(sending.document);
		const { key, source } = intend(chosen, document, sending);
		const body: HostSubmitRequest = {
			requestKey: key,
			kind: BOARD_KIND,
			normalizer: sending.document.normalizer,
			document,
			extent: sending.extent,
			...(source === undefined ? {} : { sourceKey: source }),
			...(target === NEW_WORK ? {} : { itemId: Number(target) }),
		};
		const answer = await ask(signal, async () => session.submitVersion(chosen, body, cancel));
		if (answer === undefined) {
			return;
		}
		if (!answer.ok) {
			busy = false;
			const { problem } = answer;
			if (problem.slug === "request-key-reused") {
				attempt = undefined;
			}
			if (problem.status === 429) {
				message = waitText(problem);
			} else if (problem.slug === "unknown-team") {
				teamGone(chosen.teamName);
				return;
			} else if (problem.slug === "unknown-item") {
				if (!(await loadItems())) {
					return;
				}
				target = "";
				message = "That item is no longer in this team. Choose where the work goes.";
			} else {
				message = submissionText(problem);
			}
			emit();
			if (itemsMissing) {
				// The submission took the place of Try again, so the items are read again without it.
				void loadItems(true);
			}
			return;
		}
		attempt = undefined;
		const { itemId, versionId, sequence, submittedAt, sourceKey } = answer.value;
		// The node keeps the key of the stored snapshot. An unchanged document returns the version that already held it,
		// with that version's own key, so the node never holds a key that no snapshot carries.
		const mark =
			sending.root === undefined || sourceKey === undefined
				? undefined
				: { node: sending.root, source: sourceKey };
		submitted = {
			versionId,
			// A cell is part of its table, not a selectable Figma node.
			nodes: new Map(
				sending.document.elements.map((e) => [e.id, e.kind === "cell" ? e.parent : e.id]),
			),
		};
		// The next submission of this panel is a new version of the same work, unless the member chooses New work.
		if (!items.some((item) => item.itemId === itemId)) {
			items = [
				{
					itemId,
					kind: BOARD_KIND,
					newestSequence: sequence,
					newestSubmittedAt: submittedAt,
					newestVersionId: versionId,
				},
				...items,
			];
		}
		target = String(itemId);
		await startReview(chosen, versionId, sequence, mark);
		if (!signal.aborted && gone === "") {
			// The newest version of each item has moved on.
			void loadItems(true);
		}
	}

	return {
		view,

		/** The member's teams, or `undefined` once the connection ends. */
		setTeams(next: readonly HostTeam[] | undefined) {
			const first = teams === undefined;
			teams = next;
			if (next === undefined) {
				endScope();
				team = undefined;
				emit();
				return;
			}
			const current = next.find(
				(entry) => team !== undefined && teamValue(entry) === teamValue(team),
			);
			if (current !== undefined) {
				team = current;
				gone = "";
				emit();
			} else if (first && next.length === 1 && next[0] !== undefined) {
				selectTeam(next[0]);
			} else if (team === undefined) {
				emit();
			} else {
				// The member chooses the next team. Never moves their work to the one that is left.
				const text =
					gone === "" ? `Hephaestus no longer lists ${isolated(team.teamName)} for you.` : gone;
				endScope();
				team = undefined;
				message = text;
				emit();
			}
			void openWanted();
		},

		/** The relaunch button of a node with a source key: opens its latest feedback, once the member is connected. */
		showFeedback(source: string) {
			acted += 1;
			wanted = source;
			void openWanted();
		},

		chooseTeam(value: string) {
			acted += 1;
			const next = teams?.find((entry) => teamValue(entry) === value);
			if (!busy && next !== undefined && (team === undefined || teamValue(team) !== value)) {
				selectTeam(next);
			}
		},

		chooseTarget(value: string) {
			acted += 1;
			if (
				!busy &&
				target !== value &&
				(value === NEW_WORK || items.some(({ itemId }) => String(itemId) === value))
			) {
				target = value;
				if (open !== undefined) {
					// The review of one item never stands under the choice of another.
					stopWatching();
					open = undefined;
					message = "";
				}
				emit();
			}
		},

		/** What the member sees in the preview now, or `undefined` while it is stale or not shown. */
		setPreview(next: PreviewToSend | undefined) {
			approved.abort();
			preview = next;
			emit();
		},

		submit,

		back() {
			acted += 1;
			stopWatching();
			open = undefined;
			message = "";
			emit();
		},

		/** "Try again": the review request of a stored version, or the read of the team's items. */
		async retry() {
			acted += 1;
			const chosen = team;
			if (busy || chosen === undefined || retry === undefined) {
				return;
			}
			if (retry.kind === "items") {
				await loadItems();
				return;
			}
			busy = true;
			await startReview(chosen, retry.versionId, retry.sequence, retry.mark);
		},

		async showLatest() {
			acted += 1;
			const latest = chosenItem()?.latestReview;
			if (!busy && team !== undefined && latest !== undefined) {
				await openReview(team, latest.reviewId);
			}
		},

		async checkAgain() {
			acted += 1;
			if (team !== undefined && open !== undefined) {
				await openReview(team, open.reviewId);
			}
		},
	};
}
