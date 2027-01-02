import assert from "node:assert/strict";
import { test } from "node:test";
import { z } from "zod";
import type { Finding } from "#src/mentoring/sessions/together/contract.ts";
import { pictureText } from "#src/mentoring/sessions/together/render.ts";
import { form, type Evidence } from "#src/reviews/runs/checks.ts";
import { ownPractice } from "#src/reviews/workflows/catalog/own-practice.ts";
import type { Query } from "#src/reviews/workflows/contract/kit.ts";
import { CourseModel, type CourseExample } from "./course-model.ts";

const [clear] = ownPractice.pull_request.criteria;
const named = (text: string) => text.replace("{{name}}", "Explain the fallback");
const asked = [
	{
		subject: { id: "item", version: "v", pages: [] },
		criterion: {
			...clear,
			version: "1",
			question: named(clear.question),
			basis: [{ kind: "PASSAGE" as const, text: "Explain the fallback" }],
		},
	},
];

function source(query: Query, key: string, text: string, facts?: Evidence["facts"]): Evidence {
	const id = JSON.stringify(query);
	const receipt = {
		id,
		pin: {
			work: "4",
			revision: "v",
			asOf: "2027-01-01T00:00:00Z",
			manifest: { id: "m", digest: "m" },
		},
		scope: ("partType" in query ? query.partType : undefined) ?? "items",
		query,
		scanned: 1,
		matches: 1,
		total: 1,
		status: "complete" as const,
		omitted: [] as const,
	};
	const page = {
		id: `${id}.0`,
		receipt: id,
		source: `part:${id}.0`,
		revision: "v",
		version: "v",
		path: key,
		partType: receipt.scope,
		partKey: key,
		from: 1,
		to: text.split("\n").length,
		text,
		plain: text,
	};
	return facts ? { receipt, pages: [], facts } : { receipt, pages: [page] };
}

const user = (content: Message["content"]) => ({ role: "user", content });

/** The requests are the ones that the runtime sends, and the runtime must take each answer. */
function world(example: CourseExample, partTypes: string[]) {
	const model = new CourseModel(example);
	const itself = source({ op: "open", item: "4" }, "", "", {
		title: example.title,
		item: "4",
		partTypes,
	});
	function call(tool: string, stream: boolean, ...messages: Message[]) {
		return model.answer({
			model: "stand-in",
			stream,
			messages,
			tools: [{ function: { name: tool } }],
		}).body;
	}
	return {
		model,
		session: (tool: string, text: string) => call(tool, true, user(text)),
		review: (parts: Evidence[], about?: string) => {
			const request = form({
				asked,
				evidence: [itself, ...parts],
				earlier: [],
				...(about === undefined ? {} : { question: about }),
			});
			return {
				open: () => call("open", false, user(request.content)),
				after: (read: Evidence) => request.show(read),
				answer: (...more: Message["content"][]) => {
					const body = call("respond", false, user(request.content), ...more.map(user));
					const { choices } = completion.parse(JSON.parse(body));
					const said: unknown = JSON.parse(choices[0].message.tool_calls[0].function.arguments);
					const { value, faults } = request.parse(said);
					assert.deepEqual(faults, []);
					assert.ok(request.made(value));
					return value.answers[0]?.answer;
				},
			};
		},
	};
}
interface Message {
	role: string;
	content: string | { type: string; image_url: { url: string } }[];
}
const completion = z.object({
	choices: z.tuple([
		z.object({
			message: z.object({
				tool_calls: z.tuple([z.object({ function: z.object({ arguments: z.string() }) })]),
			}),
		}),
	]),
});
const pixels = (data: string) => [
	{ type: "image_url", image_url: { url: `data:image/png;base64,${data}` } },
];
const text = (words: string) => source({ op: "open", item: "4", partType: "text" }, "text", words);
const comment = (key: string, words: string) =>
	source({ op: "open", item: "4", partType: "comment", partKey: key }, key, words);

/** The plan as the session reads it, so the recorded model cannot wait for words that are no longer there. */
const plan = (finding: Finding) =>
	pictureText({
		matter: { kind: "item", id: "4" },
		item: {
			n: 1,
			revision: "v",
			problems: [
				{
					id: "entry",
					people: ["1"],
					serious: true,
					state: "open",
					version: 1,
					revision: "v",
					finding,
				},
			],
			entries: [
				{ key: "entry|1|work", problem: "entry", person: "1", place: "work", state: "planned" },
			],
		},
	});

void test("the recorded model reads the reply of the author before it corrects its own comment", () => {
	const example = {
		title: "Limits",
		passage: "The default is ten.",
		place: "Limits#1",
		explanation: "This protects the queue.",
		objection: "The reason is in the next paragraph.",
		comment: "Why ten?",
		correction: "I missed the reason.",
	};
	const { model, review, session } = world(example, ["text", "comment"]);
	const words = text(`${example.passage}\n${example.explanation}`);
	assert.equal(review([words]).answer(), "no");
	const why = { severity: "MAJOR", why: example.comment } as const;
	assert.throws(() => session("comment", plan({ ...why, statement: "Another problem." })));
	const found = { ...why, statement: "The fallback for `limit` needs an explanation." };
	assert.match(session("comment", plan(found)), /Why ten/u);
	const about = "Read reply 901 in thread 9. Does it change Finding 1?";
	assert.throws(() => review([words, comment("901", "Unrelated.")], about).answer());
	const again = review([words, comment("90", example.objection)], about);
	const open = again.open();
	assert.ok(open.includes("comment") && open.includes("901"));
	assert.throws(() => again.answer(again.after(comment("902", example.objection))));
	assert.equal(again.answer(again.after(comment("901", example.objection))), "yes");
	const edit = session(
		"edit",
		'- entry|1|work: a correction is owed\n  Earlier: original, a comment of Hephaestus in thread first "Why ten?"',
	);
	assert.ok(
		edit.includes("original") && edit.includes("first") && edit.includes(example.correction),
	);
	model.verify();
});

void test("the recorded model opens what the request does not show", () => {
	const example = {
		title: "Limits",
		passage: "QueueTest failed",
		place: "limits.ts#L1",
		open: "ci_job",
		explanation: "There is room for ten.",
		objection: "See below.",
		comment: "Why ten?",
		correction: "I missed it.",
	};
	const { review } = world(example, ["text", "ci_job"]);
	const first = review([text(example.explanation)]);
	assert.match(first.open(), /ci_job/u);
	const jobs = source({ op: "open", item: "4", partType: "ci_job" }, "7", example.passage);
	assert.equal(first.answer(first.after(jobs)), "no");
	assert.throws(() =>
		world(example, ["text"])
			.review([text(example.explanation)])
			.open(),
	);
});

void test("the design reviewer requires the frame pixels before it judges the design", () => {
	const { review } = world(
		{
			title: "Limits",
			passage: "Ten",
			place: "6:7",
			frameImage: "AQID",
			explanation: "There is room for ten.",
			objection: "See below.",
			comment: "Why ten?",
			correction: "I missed it.",
		},
		["node"],
	);
	const first = review([source({ op: "open", item: "4", partType: "node" }, "6:7", "Ten")]);
	const open = first.open();
	assert.ok(open.includes("picture") && open.includes("6:7"));
	assert.throws(() => first.answer());
	assert.throws(() => first.answer(pixels("AAAA")));
	assert.equal(first.answer(pixels("AQID")), "no");
});

void test("a question must open the exact search hit and see the answer before replying", () => {
	const question = {
		text: "Who verifies the release?",
		filter: "release",
		kind: "outline.document",
		partType: "text",
		title: "Weekly tasks",
		link: "https://wiki.example/doc/tasks",
		answer: "Asha verifies the release.",
	};
	const model = new CourseModel({
		question,
		title: question.title,
		passage: question.answer,
		place: "Assignment",
		explanation: "Asha is on call.",
		objection: "See the schedule.",
		comment: "Why Asha?",
		correction: "I missed the schedule.",
	});
	assert.equal(model.stage, "question");
	function call(name: string, result?: unknown) {
		const messages = [{ role: "user", content: question.text }];
		if (result !== undefined) {
			messages.push({ role: "tool", content: JSON.stringify(result) });
		}
		return model.answer({
			model: "stand-in",
			stream: true,
			messages,
			tools: [{ function: { name } }],
		}).body;
	}
	assert.match(call("find"), /release/u);
	assert.equal(model.stage, "find");
	assert.throws(() => call("open", { state: "candidates", items: [] }));
	const item = "item:42";
	const { title, kind, link, partType } = question;
	assert.match(
		call("open", { state: "candidates", items: [{ item, title, kind, link }] }),
		/item:42/u,
	);
	assert.equal(model.stage, "open");
	// The shared session can finish its correction while the personal session waits for open.
	const shared = model.answer({
		model: "stand-in",
		stream: true,
		messages: [
			{
				role: "user",
				content: "Input of this turn.\nNobody wrote here. Something arrived for you.",
			},
		],
		tools: [{ function: { name: "end" } }],
	});
	assert.match(shared.body, /No further action is due/u);
	assert.equal(model.stage, "open");
	const read = { state: "opened", item, partType, content: [{ content: question.answer }] };
	assert.throws(() => call("reply", { ...read, item: "item:43" }));
	assert.throws(() => call("reply", { ...read, content: [{ content: title }] }));
	assert.match(call("reply", read), /Asha verifies/u);
	assert.equal(model.stage, "review");
});
