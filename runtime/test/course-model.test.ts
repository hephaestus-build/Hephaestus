import assert from "node:assert/strict";
import { test } from "node:test";
import { CourseModel, type CourseExample } from "./course-model.ts";

for (const discussion of ["comments", "discussion"] as const) {
	void test(`the recorded model reads the authorized ${discussion} member before correcting its comment`, () => {
		const example: CourseExample = {
			title: "Limits",
			passage: "The default is ten.",
			place: "Limits#1",
			explanation: "This protects the queue.",
			objection: "The reason is in the next paragraph.",
			comment: "Why ten?",
			correction: "I missed the reason.",
			discussion,
		};
		const model = new CourseModel(example);
		function request(tool: string, stream: boolean, ...inputs: string[]) {
			return model.answer({
				model: "stand-in",
				stream,
				messages: inputs.map((content) => ({ role: "user", content })),
				tools: [{ function: { name: tool } }],
			}).body;
		}
		const prompt = JSON.stringify({
			instruction: "Explain the fallback in Limits. Read reply actual in thread first.",
			evidence: [
				{
					receipt: { pin: { work: "item" } },
					pages: [
						{
							source: "body",
							revision: "v1",
							lines: [
								[1, example.passage],
								[2, example.explanation],
							],
						},
					],
				},
			],
		});
		assert.match(request("respond", false, prompt), /NOT_MET/u);
		assert.match(
			request("comment", true, "- entry|work: for Explain the fallback on the work, planned"),
			/Why ten/u,
		);
		const open = request("open", false, prompt);
		assert.ok(open.includes(discussion) && open.includes("actual"));
		const reply = (member: string, line: string) =>
			JSON.stringify({
				result: {
					receipt: { status: "complete", query: { op: "open", part: discussion, member } },
					pages: [{ lines: [[1, line]] }],
				},
			});
		assert.throws(() => request("respond", false, prompt, reply("different", example.objection)));
		assert.throws(() => request("respond", false, prompt, reply("actual", "Unrelated.")));
		assert.match(
			request("respond", false, prompt, reply("actual", example.objection)),
			/I missed the reason/u,
		);
		const edit = request(
			"edit",
			true,
			'- entry|work: a correction is owed\n  Earlier: original, a comment of Hephaestus in thread first "Why ten?"',
		);
		assert.ok(
			edit.includes("original") && edit.includes("first") && edit.includes(example.correction),
		);
		model.verify();
	});
}

void test("the design reviewer requires the frame pixels before it judges the design", () => {
	const model = new CourseModel({
		title: "Limits",
		passage: "Ten",
		place: "6:7",
		frameImage: "AQID",
		explanation: "There is room for ten.",
		objection: "See below.",
		comment: "Why ten?",
		correction: "I missed it.",
		discussion: "comments",
	});
	const prompt = JSON.stringify({
		instruction: "Explain the fallback in Limits.",
		evidence: [
			{
				receipt: { pin: { work: "4" } },
				pages: [{ source: "pages", revision: "42", path: "6:7", lines: [[1, "Ten"]] }],
			},
		],
	});
	const answer = (tool: string, pixels?: string) =>
		model.answer({
			model: "stand-in",
			stream: false,
			tools: [{ function: { name: tool } }],
			messages: [
				{ role: "user", content: prompt },
				...(pixels === undefined
					? []
					: [
							{
								role: "user",
								content: [
									{ type: "image_url", image_url: { url: `data:image/png;base64,${pixels}` } },
								],
							},
						]),
			],
		}).body;
	const open = answer("open");
	assert.ok(open.includes("image") && open.includes("6:7"));
	assert.throws(() => answer("respond"));
	assert.throws(() => answer("respond", "AAAA"));
	assert.match(answer("respond", "AQID"), /NOT_MET/u);
});

void test("a question must open the exact search hit and see the answer before replying", () => {
	const question = {
		text: "Who verifies the release?",
		filter: "release",
		kind: "outline.document",
		part: "body",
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
		discussion: "comments",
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
	const { title, kind, link, part } = question;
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
	const read = { state: "opened", item, part, content: [{ content: question.answer }] };
	assert.throws(() => call("reply", { ...read, item: "item:43" }));
	assert.throws(() => call("reply", { ...read, content: [{ content: title }] }));
	assert.match(call("reply", read), /Asha verifies/u);
	assert.equal(model.stage, "review");
});
