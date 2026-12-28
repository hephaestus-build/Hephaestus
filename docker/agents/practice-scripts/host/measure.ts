import { mkdir, readFile, writeFile } from "node:fs/promises";
import path from "node:path";
import { pathToFileURL } from "node:url";
import { parseArgs } from "node:util";

import { z } from "zod";

import type { Outside, RunAgent } from "./contract.ts";
import { reviewInputSchema } from "./input.ts";
import { localServer } from "./local.ts";
import { runReview } from "./review.ts";

const args = z
	.object({
		input: z.string(),
		work: z.string(),
		agent: z.string(),
		out: z.string(),
		toolSet: z.enum(["four", "six"]).optional(),
	})
	.parse(
		parseArgs({
			options: {
				input: { type: "string" },
				work: { type: "string" },
				agent: { type: "string" },
				out: { type: "string" },
				toolSet: { type: "string" },
			},
		}).values,
	);
const input = reviewInputSchema.parse(JSON.parse(await readFile(args.input, "utf8")));
const mod: unknown = await import(pathToFileURL(path.resolve(args.agent)).href);
const { runAgent } = z
	.object({
		runAgent: z.custom<RunAgent>(
			(value) => typeof value === "function",
			"The agent module must export runAgent.",
		),
	})
	.parse(mod);

const toolSet = args.toolSet ?? "six";
const local = await localServer(input, args.work);
await mkdir(args.out, { recursive: true });
const calls: Parameters<NonNullable<Outside["record"]>>[0][] = [];
try {
	await runReview(input, {
		server: local.server,
		runAgent,
		toolSet,
		folder: args.work,
		signal: new AbortController().signal,
		record: (call) => {
			calls.push(call);
		},
	});
} finally {
	await Promise.all(
		calls.map(async (call) =>
			writeFile(
				path.join(args.out, `call-${call.key}.json`),
				`${JSON.stringify({ ...call, log: local.logs.get(call.key) }, null, 2)}\n`,
			),
		),
	);
	await writeFile(
		path.join(args.out, "results.json"),
		`${JSON.stringify(
			{ toolSet, finished: local.finished, practices: Object.fromEntries(local.results) },
			null,
			2,
		)}\n`,
	);
}
