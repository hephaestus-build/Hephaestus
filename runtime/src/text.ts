import { z } from "zod";
import { WorkflowError, code } from "./channel.ts";
import type { Java } from "./contract/boundary.ts";
import { InterruptedError } from "./interrupted.ts";
import { model } from "./models.ts";
import type { TextStart } from "./schema.ts";
import { sha, type Host } from "./transport.ts";

type End = Extract<Java["record"]["request"], { kind: "text" }>;

async function ask(host: Host, { run, system, prompt }: TextStart): Promise<End> {
	const asked = await sha(`${system}\n${prompt}`);
	try {
		const reply = await model(host, ["text"], "text", [
			{ role: "system", content: system },
			{ role: "user", content: prompt },
		]);
		if ("partial" in reply) {
			throw new WorkflowError("ANSWER_TOO_LONG");
		}
		return { run, position: 1, kind: "text", asked, state: "finished", text: reply.answer };
	} catch (error) {
		if (error instanceof InterruptedError) {
			throw error;
		}
		return { run, position: 1, kind: "text", asked, state: "failed", reason: code(error) };
	}
}

/** One model call. The answer stays in this run until Java has recorded it and erases the run. */
export async function runText(host: Host, a: TextStart) {
	host.deadline = Date.parse(a.deadline);
	const end = await ask(host, a);
	if (end.state === "failed" && end.reason === "STOPPED") {
		return "canceled";
	}
	await host.java("record", "1", end, z.strictObject({ position: z.literal(1) }));
	return end.state;
}
