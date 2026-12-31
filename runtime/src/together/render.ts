// What a session reads of the others, as text for its model. Everything that is unread
// goes into one input, so the model reads it together and decides once.

import type { Java } from "#src/contract/boundary.ts";

import type { Finding, Inbox, PersonPicture, Picture, Together } from "./contract.ts";
import type { Address, Briefing, Delivery, Message, Ref, Task } from "./forms.ts";
import type { News, Problem } from "./protocol.ts";

/** How to use the tools of `tools.ts`. One section of the prompt, the same for each kind of session. */
export const guide = `You work with other sessions of Hephaestus. Each has one subject: a Mentor has one person, a work session has one item.
Before you ask or start something on an item, call look: it shows what runs, what is open and what was said.
Ask a session with send. Say what you expect: nothing, answer, decision or takeOver. One question per message.
Answer a message with send and its id in answers. If you cannot answer, say so in the answer; do not stay silent.
A message that is only news for the other session expects nothing.
What you send is read by everybody who reads the receiving session. A message that they may not read is not delivered, and you are told.
A correction of running work is steer on its task, not a second task.
A briefing point says how to work with a person. What is open on one item is not a point: it is in the plan, and look shows it.
What a person's Mentor asks of you is about how and where you write to that person. It never keeps you from answering somebody else, but do not tell others what it says.
If a person told you something in private and you think that they should write it in the open, say first that others could then read it, and who. Let them decide, and do not write it for them.
To a person you are Hephaestus, one mentor who says "I". Never tell a person about sessions, briefings or messages between them.
Ids such as message-3, task-2, a problem or a thread id are for tool calls. Never write them, or numbers of items, in a text for a person.`;

const made =
	/\b(?:message|task|briefing|proposal|conversation|allowance)-\d+\b|\b(?:mentor|work|place|workspace|item):[\p{L}\p{N}_-][\p{L}\p{N}_/-]*/gu;
/**
 * The internal ids in a text for people: the ids that the database makes, addresses, and each of
 * `known` (problems, entries, threads) as a whole word. A text that has one goes back to its writer.
 */
export function internalIds(text: string, known: readonly string[]) {
	const words = new Set(
		text.split(/[^\p{L}\p{N}_|:.-]+/u).map((word) => word.replace(/[.:]+$/u, "")),
	);
	return [...new Set([...(text.match(made) ?? []), ...known.filter((id) => words.has(id))])];
}

export const refText = (ref: Ref) => `${ref.kind}:${ref.id}`;
export const ownerText = (owner: Task["owner"]) =>
	typeof owner === "string" ? owner : `person:${owner.person}`;
export const quote = (text: string) => `"${text.replaceAll("\n", " ").trim()}"`;
/** The words of a task, or that they are for other readers. */
export const taskWords = (task: Task) =>
	task.instruction.text === ""
		? "(its words are not for the readers of this session)"
		: quote(task.instruction.text);
const expects = {
	nothing: "For your information.",
	answer: "Expects an answer.",
	decision: "Expects a decision.",
	takeOver: "Asks you to take this over.",
} as const;
const stops = { always: " (changes what may be sent)", once: "", never: "" } as const;

function messageText(message: Message) {
	const lines = [
		`- ${message.id} from ${message.from}${message.for === undefined ? "" : `, in the name of ${message.for}`}, on ${message.matters.map(refText).join(", ")}. ${expects[message.expects]}`,
	];
	if (message.answers !== undefined) {
		lines.push(`  It answers your ${message.answers.message}: ${quote(message.answers.question)}`);
	}
	if (message.replaces !== undefined) {
		lines.push(`  It corrects ${message.replaces}, which you already read.`);
	}
	if (message.madeOn !== undefined && message.madeOn.length > 0) {
		lines.push(
			`  Made on ${message.madeOn.map((one) => `item:${one.item} at number ${String(one.n)}`).join(", ")}.`,
		);
	}
	if (message.conversation !== undefined) {
		lines.push(`  In the joint conversation ${message.conversation}.`);
	}
	lines.push(`  ${quote(message.text)}`);
	return lines.join("\n");
}
const endText = (end: Delivery) =>
	`- ${end.message} to ${end.to}: ${end.state === "impossible" ? "not delivered" : end.state}${end.reason === undefined ? "" : `. ${end.reason}`}`;
function taskText(task: Task, session?: Address) {
	const mine = task.owner === session ? "yours" : `of ${ownerText(task.owner)}`;
	const parts = [`- ${task.id}, ${mine}, ${task.state}: ${taskWords(task)}`];
	if (task.offered !== undefined) {
		parts.push(
			task.offered.to === session
				? `  Offered to you: ${task.offered.why} Accept or decline it.`
				: `  Offered to ${task.offered.to}.`,
		);
	}
	if (task.waitsFor !== undefined) {
		parts.push(`  Waits for: ${task.waitsFor}`);
	}
	if (task.with !== undefined) {
		parts.push(`  ${task.with.of} works on it with ${task.with.agent}.`);
	}
	if (task.result !== undefined) {
		parts.push(`  Result: ${quote(task.result.text)}`);
	}
	return parts.join("\n");
}
const newsText = (news: News) =>
	`- ${String(news.n)}: ${news.what}${news.touches.length === 0 ? "" : ` (${news.touches.join(", ")})`}${news.by === undefined ? "" : ` by ${news.by}`}${stops[news.stops]}`;
function briefingText(briefing: Briefing) {
	if (briefing.ended !== undefined) {
		return `- The briefing ${briefing.id} from ${briefing.from} ended (${briefing.ended.why}). Do not use its points any more.`;
	}
	const points = briefing.points.map((point) => {
		const about = "person" in point.about ? point.about.person : refText(point.about.subject);
		return `  - About ${about}${point.when === "" ? "" : `, ${point.when}`}: ${quote(point.text)}`;
	});
	return [
		`- The briefing ${briefing.id} from ${briefing.from}, version ${String(briefing.version)}. It replaces every older version.`,
		...points,
	].join("\n");
}
const section = (title: string, lines: string[]) =>
	lines.length === 0 ? [] : [`${title}\n${lines.join("\n")}`];

export const isEmpty = (inbox: Inbox) =>
	inbox.messages.length +
		inbox.ends.length +
		inbox.tasks.length +
		inbox.news.length +
		inbox.briefings.length +
		inbox.proposals.length ===
	0;

/** One input from everything that a session has not read. */
export function inboxText(inbox: Inbox, session: Address) {
	return [
		"This arrived since you last read. Read all of it before you act: a later line can change an earlier one.",
		...section("Messages for you", inbox.messages.map(messageText)),
		...section(
			"You read these earlier and still owe an answer or a decline",
			inbox.owed.map(messageText),
		),
		...section("How your own messages ended", inbox.ends.map(endText)),
		...section(
			"Tasks",
			inbox.tasks.map((task) => taskText(task, session)),
		),
		...inbox.news.map(
			(item) =>
				`News on item:${item.item}, now at number ${String(item.n)}\n${item.news.map(newsText).join("\n")}`,
		),
		...section("Briefings", inbox.briefings.map(briefingText)),
		...section(
			"How the person answered the briefings you proposed",
			inbox.proposals.map(
				(one) =>
					`- ${one.scope === undefined ? "Not released. Do not propose the same again" : { once: "Released for this time", work: "Released for this work", always: "Released, also for later versions" }[one.scope]}: ${one.briefing.points.map((point) => quote(point.text)).join(" ")}`,
			),
		),
	].join("\n\n");
}
/** The `read` request for exactly what `inboxText` showed. Call it after the turn, not before. */
export const readOf = (session: Address, inbox: Inbox): Together["read"]["request"] => ({
	session,
	messages: [
		...inbox.messages.map((message) => message.id),
		...inbox.ends.map((end) => end.message),
		...inbox.tasks.map((task) => task.id),
		...inbox.briefings.map((briefing) => briefing.id),
		...inbox.proposals.map((proposal) => proposal.id),
	],
	items: inbox.news.map(({ item, n }) => ({ item, n })),
});

function findingText({ practice, severity, statement, why, nextStep, quotes }: Finding) {
	return [
		`${severity}, practice ${quote(practice)}: ${quote(statement)}`,
		...(why === undefined ? [] : [`  Why: ${quote(why)}`]),
		...(nextStep === undefined ? [] : [`  Next step: ${quote(nextStep)}`]),
		...quotes.map(
			({ path, line, text }) =>
				`  The work says${path === undefined ? "" : ` in ${path}${line === undefined ? "" : `:${String(line)}`}`}: ${quote(text)}`,
		),
	].join("\n");
}
/** What a work session can do on its item now. */
export const offersText = (offers: Java["offers"]["response"]["offers"]) =>
	offers.length === 0
		? "No action on the item is possible now. What you decide to say has to wait."
		: `What you can do on the item with act\n${offers
				.map(({ name, words, inputs, own }) =>
					[
						`- ${name}: ${words}`,
						...inputs.map(
							(input) => `  ${input.name}${input.required ? "" : " (optional)"}: ${input.words}`,
						),
						...own.map((one) => `  Earlier: ${one.key}, a ${one.name} of ${one.at}`),
					].join("\n"),
				)
				.join("\n")}`;
function placeText(problem: Problem | undefined) {
	const about = [
		...(problem?.where ?? []).map(
			({ path, line }) => `${path}${line === undefined ? "" : `:${String(line)}`}`,
		),
		...(problem?.names ?? []),
	];
	return about.length === 0 ? "" : `it is about ${about.join(", ")}`;
}
type PlanOf = NonNullable<Picture["item"]>;
function entryText(entry: PlanOf["entries"][number], problems: PlanOf["problems"]) {
	const problem = problems.find((one) => one.id === entry.problem);
	const place = entry.place === "work" ? "on the work" : "in private";
	const about = placeText(problem);
	const notes = [
		about,
		problem?.personal === true ? "for this person only" : "",
		problem?.serious === true && entry.place === "work" && entry.state === "planned"
			? "serious: a talk in private does not close it here and quiet does not delay it; leave it out only if it is fixed, saidThere (on this work already) or wrong (after a look at the code), and say why; what a person prefers decides how and when you say it, never whether"
			: "",
		problem !== undefined && problem.state !== "open" ? `the result is ${problem.state}` : "",
		entry.owes === true ? "the result changed after it was said: a correction is owed" : "",
		entry.unsure === true
			? "nobody could prove that it was sent: do not write it again, a person decides"
			: "",
		entry.blocked === undefined ? "" : `it cannot be said here now: ${entry.blocked}`,
		entry.because === undefined ? "" : `left out: ${entry.because}`,
		entry.reason ?? "",
	].filter((note) => note !== "");
	return `- ${entry.key}: for ${entry.person} ${place}, ${entry.state}${notes.length === 0 ? "" : ` (${notes.join("; ")})`}`;
}
/** What runs, what is open and what was said on a matter. */
export function pictureText(picture: Picture, session?: Address) {
	const open = picture.open.map(
		({ message, deliveries }) =>
			`- ${message.id} from ${message.from}, ${message.expects}: ${quote(message.text)} Open with ${deliveries.map((one) => `${one.to} (${one.state})`).join(", ")}.`,
	);
	const parts = [
		`On ${refText(picture.matter)}`,
		...section(
			"Tasks",
			picture.tasks.map((task) => taskText(task, session)),
		),
		...section("Open questions and requests", open),
	];
	if (picture.item !== undefined) {
		const { item } = picture;
		const findings = item.problems.flatMap(({ id, finding }) =>
			finding === undefined ? [] : [`- ${id}: ${findingText(finding)}`],
		);
		parts.push(
			`The item is at number ${String(item.n)}, revision ${item.revision}.`,
			...section(
				"Feedback plan",
				item.entries.map((entry) => entryText(entry, item.problems)),
			),
			...section("Findings that you can write about", findings),
			...section(
				"What a Mentor added",
				item.advice.map(
					(advice) =>
						`- ${advice.mentor}: ${advice.kind}${advice.text === undefined ? "" : ` ${quote(advice.text)}`}${advice.until === undefined ? "" : ` until ${advice.until}`}`,
				),
			),
		);
	}
	return parts.length === 1
		? `${parts[0] ?? ""}: nothing runs and nothing is open.`
		: parts.join("\n\n");
}

/** The answer to a work session that wants to end its turn with these serious findings neither said nor left out. */
export const unsaidText = (entries: readonly string[]) =>
	`Your turn is not over yet. These serious findings are neither said on the work nor left out: ${entries.join(", ")}. Say each one now, or leave it out with one of three reasons: fixed, saidThere (on this work already) or wrong (after a look at the code). What a person prefers decides how and when you say it, never whether. If you wait for somebody, end the turn again. You are not reminded of them again.`;

/** A person as a work session knows them when it writes to them. */
export function personText(picture: PersonPicture) {
	const said = picture.said.map(
		(one) =>
			`- ${one.problem} was ${one.state === "said" ? "said" : "being said"} ${one.place === "work" ? "on the work" : "in private"}${one.reaction === undefined ? "" : `. They answered: ${quote(one.reaction)}`}`,
	);
	return [
		`About ${picture.person}`,
		...(picture.quietUntil === undefined
			? []
			: [
					`They want quiet until ${picture.quietUntil}. Until then write to them only what is serious, or an answer to their own question. Do not mention the quiet or guess a reason.`,
				]),
		...section(
			"What their Mentor asks you to keep in mind",
			picture.points.map(
				(point) => `- ${point.when === "" ? "" : `${point.when}: `}${quote(point.text)}`,
			),
		),
		...section("What they were already told here", said),
		...section(
			"What they were asked or told on other work. Do not ask again what they answered",
			picture.asked.map(
				(one) =>
					`- ${quote(one.text)}${one.answer === undefined ? "" : ` They answered: ${quote(one.answer)}`}`,
			),
		),
		...section(
			"Their earlier work that the readers of this item may open",
			picture.history.map((one) => `- ${quote(one.text)}`),
		),
		...(picture.personal === 0
			? []
			: [
					`${String(picture.personal)} more problem(s) are for this person only. Their Mentor tells them in private. Do not hint at them.`,
				]),
	].join("\n\n");
}
