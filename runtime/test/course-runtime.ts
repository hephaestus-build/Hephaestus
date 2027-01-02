import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { once } from "node:events";
import { appendFileSync, mkdirSync, readFileSync, unlinkSync, writeFileSync } from "node:fs";
import { createServer, type Server } from "node:http";
import path from "node:path";
import { json } from "node:stream/consumers";
import { z } from "zod";
import { engineWithProvider } from "../../scripts/lib/replay-engine.ts";
import { standInBucket } from "../../scripts/lib/stand-in-bucket.ts";
import { CourseModel, type CourseExample } from "./course-model.ts";
import { plantedKey } from "./provider.ts";
import { Workers } from "./workers.ts";

const cwd = path.resolve(import.meta.dirname, "..");
const host = "127.0.0.1";
async function listen(server: Server, port: number) {
	server.listen(port, host);
	await once(server, "listening");
	const address = server.address();
	assert.ok(address !== null && typeof address !== "string");
	return address.port;
}

/**
 * The application test supplies the Java callback, the storage directory and both public ports.
 *
 * @param saved the port in the provider address that the course saves through the API. The engine sends each request to
 *   a provider of its own, which refuses one that has not this address and the saved key.
 */
export async function startCourseRuntime(
	saved: number,
	example: CourseExample | (Pick<CourseModel, "failed" | "answer" | "verify"> & { stage: string }),
) {
	const env = z
		.object({
			HEPHAESTUS_RUNTIME_PORT: z.coerce.number().int().positive(),
			HEPHAESTUS_RUNTIME_URL: z.url(),
			HEPHAESTUS_RUNTIME_TOKEN: z.string().min(1),
			HEPHAESTUS_E2E_RUNTIME_STATE: z.string().min(1),
			HEPHAESTUS_EVIDENCE_ENDPOINT: z.url(),
			HEPHAESTUS_EVIDENCE_BUCKET: z.string().min(1),
		})
		.parse(process.env);
	execFileSync(process.execPath, ["build.ts"], { cwd });
	await using workers = new Workers();
	// A timeout in the Java test sends SIGTERM to this process.
	let lifetime: AsyncDisposableStack = workers;
	const stop = () => {
		process.exitCode = 1;
		void lifetime.disposeAsync();
	};
	process.once("SIGTERM", stop);
	workers.defer(() => {
		process.off("SIGTERM", stop);
	});
	const model = "answer" in example ? example : new CourseModel(example);
	const stages = path.join(env.HEPHAESTUS_E2E_RUNTIME_STATE, "model.jsonl");
	const failed = new Set<"conversation" | "review">();
	const provider = workers.use(
		createServer((req, res) => {
			async function respond() {
				try {
					assert.equal(req.url, "/model/v1/chat/completions");
					assert.equal(req.headers.host, `${host}:${saved}`);
					assert.ok(req.headers.authorization === `Bearer ${plantedKey}`, "The saved key");
					appendFileSync(
						stages,
						`${JSON.stringify({ at: new Date().toISOString(), stage: model.stage })}\n`,
					);
					const request = z
						.looseObject({ model: z.literal("stand-in"), stream: z.boolean() })
						.parse(await json(req));
					// The first request of each purpose fails, with the key in the answer as some providers do.
					const purpose = request.stream ? "conversation" : "review";
					if (!failed.has(purpose)) {
						failed.add(purpose);
						res.writeHead(503, { "retry-after": "1" }).end(`Overloaded: ${plantedKey}`);
						return;
					}
					const answer = model.answer(request);
					res.writeHead(200, { "content-type": answer.type }).end(answer.body);
				} catch {
					model.failed = true;
					console.error(`Unexpected model request during ${model.stage}`);
					res.writeHead(400).end();
				}
			}
			void respond();
		}),
	);
	const port = await listen(provider, 0);
	await listen(
		workers.use(standInBucket(env.HEPHAESTUS_EVIDENCE_BUCKET)),
		Number(new URL(env.HEPHAESTUS_EVIDENCE_ENDPOINT).port),
	);
	const config = `course-${randomUUID()}`;
	const file = path.join(cwd, "dist", `${config}.capnp`);
	const source = readFileSync(path.join(cwd, "dist/engine.capnp"), "utf8");
	writeFileSync(file, engineWithProvider(source, `${host}:${port}`));
	workers.defer(() => unlinkSync(file));
	const executor = await workers.serve("loader");
	const state = path.resolve(env.HEPHAESTUS_E2E_RUNTIME_STATE);
	mkdirSync(state, { recursive: true });
	const address = new URL(env.HEPHAESTUS_RUNTIME_URL);
	assert.equal(address.hostname, host);
	await workers.serve(
		config,
		[
			`--external-addr=java=${host}:${env.HEPHAESTUS_RUNTIME_PORT}`,
			`--external-addr=executor=${host}:${executor.port}`,
			`--directory-path=do-storage=${state}`,
		],
		{ HEPHAESTUS_RUNTIME_TOKEN: env.HEPHAESTUS_RUNTIME_TOKEN },
		address.host,
	);
	lifetime = workers.move();
	return Object.assign(lifetime, {
		verify: () => model.verify(),
		/** What called the saved provider, each with one failure. */
		called: failed,
	});
}
