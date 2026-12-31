/** Submit a question and check the owner’s history and Activity without recording their text. */
import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { parseArgs } from "node:util";

import { submitTurn } from "./lib/capacity-chat.ts";
import { ownerPage, delivered, history } from "./lib/mentor-observation.ts";
import { COMMON, commitOf, commonFrom, sleep } from "./lib/qual-args.ts";
import { Evidence, RULES } from "./lib/qual-evidence.ts";

const USAGE =
	"node scripts/qual-turn-smoke.ts --target k3d|staging --conversation-url <https://host/api/workspaces/<slug>/conversation> --token-file <file> [--question <text>] [--minutes 5]";
const { values } = parseArgs({
	options: {
		...COMMON,
		"conversation-url": { type: "string" },
		"token-file": { type: "string" },
		question: {
			type: "string",
			default: "In one sentence: what does this workspace's practice profile show?",
		},
		minutes: { type: "string", default: "5" },
	},
});
const common = commonFrom(values, USAGE);
const { cluster } = common;
const conversationUrl = values["conversation-url"];
const tokenFile = values["token-file"];
if (
	conversationUrl === undefined ||
	tokenFile === undefined ||
	tokenFile === "" ||
	!conversationUrl.startsWith("https://") ||
	!conversationUrl.endsWith("/conversation") ||
	!Number.isSafeInteger(Number(values.minutes)) ||
	Number(values.minutes) < 1
) {
	throw new Error(USAGE);
}
const TITLE = "one conversation turn runs and completes";
const evidence = new Evidence(common.out, `turn-smoke-${common.target}`);
async function smoke(base: string, file: string) {
	const token = readFileSync(file, "utf8").trim();
	if (!token) {
		throw new Error("Empty member token");
	}
	const requestId = randomUUID();
	const submitted = await submitTurn(
		base,
		token,
		{ requestId, text: values.question },
		AbortSignal.timeout(30_000),
	);
	if ("status" in submitted) {
		throw new Error(`Question refused: ${submitted.status}`);
	}
	const deadline = Date.now() + Number(values.minutes) * 60_000;
	while (Date.now() < deadline) {
		const turn = history(await ownerPage(`${base}/entries`, token), submitted.id);
		if (
			turn.status === "DONE" &&
			turn.question?.id === submitted.questionId &&
			turn.answers === 1 &&
			typeof turn.answer?.text === "string" &&
			turn.answer.text.trim() &&
			(await ownerDelivery(base, token, requestId))
		) {
			evidence.check({
				id: "turn-smoke",
				title: TITLE,
				status: "pass",
				rule: `${RULES} § Turn smoke`,
				detail: `turn ${submitted.id} has one answer and a confirmed delivery`,
			});
			return;
		}
		if (["FAILED", "STOPPED"].includes(turn.status)) {
			throw new Error(`Turn ended ${turn.status}`);
		}
		await sleep(2000);
	}
	throw new Error("Timed out waiting for an answer and confirmed delivery");
}
async function ownerDelivery(base: string, token: string, requestId: string) {
	return delivered(await ownerPage(new URL("mentor/activity", base).href, token), requestId);
}

const description = await cluster.describe();
evidence.raw("cluster.json", description);
try {
	await smoke(conversationUrl, tokenFile);
} catch (error) {
	evidence.check({
		id: "turn-smoke",
		title: TITLE,
		status: "fail",
		detail: error instanceof Error ? error.message : String(error),
	});
}
const verdict = evidence.finish({
	command: common.command,
	commit: await commitOf(),
	cluster: description,
});
process.exitCode = verdict === "PASS" ? 0 : 1;
