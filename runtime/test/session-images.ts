import assert from "node:assert/strict";
import { png } from "./png.ts";
import { accepted, World } from "./session-world.ts";

const { data, sha256 } = png;
for (const imageTokens of [undefined, 4096]) {
	await using world = new World({
		workspace: "17",
		members: ["5"],
		admins: [],
		places: {},
		items: {},
		history: {},
	});
	world.imageTokens = imageTokens;
	world.image = png;
	world.script = ({ results }) =>
		results.length === 0
			? {
					name: "open",
					arguments: { item: "pr1", partType: "attachment", partKey: "shot", as: "picture" },
				}
			: { words: "Checked." };
	await world.open();
	const to = world.personal("5");
	const at = "2026-01-01T00:00:00Z";
	await accepted(
		world.post(
			to,
			"event",
			"question",
			{
				to,
				at,
				cause: { source: "person", id: "5", at, root: "question" },
				body: {
					kind: "said",
					message: {
						conversation: "main",
						surface: { kind: "app" },
						sender: "5",
						nativeId: "question",
						revision: "1",
						at,
						text: "Check this.",
						attachments: [],
					},
				},
			},
			"5",
		),
	);
	await world.until("answer", async () => {
		const answers = await world.answers("5");
		return answers.includes("Checked.");
	});
	const prompt = world.prompts.at(-1)?.raw ?? "";
	assert.ok(prompt.includes(sha256));
	assert.ok(prompt.includes("Pat") && prompt.includes("message-v2"));
	assert.ok(!prompt.includes("hidden-"));
	assert.equal(prompt.includes("the model cannot read images"), imageTokens === undefined);
	assert.equal(prompt.includes(`data:image/png;base64,${data}`), imageTokens !== undefined);
	assert.ok(!world.stored().includes(data));
	const reads = world.calls.filter((c) => c.op === "open");
	assert.equal(reads.length, imageTokens === undefined ? 1 : 2);
	assert.equal(new Set(reads.map((c) => c.turn)).size, 1);
	assert.ok(
		(world.reservations.at(-1) ?? 0) >=
			new TextEncoder().encode(prompt).length - (imageTokens === undefined ? 0 : data.length) - 256,
	);
}
