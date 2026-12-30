import { DurableObject } from "cloudflare:workers";
import { z } from "zod";
import type { Runtime } from "#src/contract/boundary.ts";
import { refused } from "./registry.ts";
import { id } from "./schema.ts";
import { sha, type Env } from "./transport.ts";

const numberId = z.string().regex(/^[1-9]\d*$/u);
const notice = z.strictObject({
	to: z.strictObject({ kind: z.literal("mentor"), person: numberId }),
	cause: z.strictObject({ source: z.literal("review"), id, at: z.iso.datetime() }),
	event: z.strictObject({ kind: z.literal("result"), review: id, result: id }),
}) satisfies z.ZodType<Runtime["event"]["request"]>;
interface Entry {
	workspace: string;
	audience: "PERSONAL" | "BOARD";
	generation: number;
	body: z.infer<typeof notice>;
}
const acknowledged = (position: number) => ({ ok: true, value: { position } });

export async function receiveResult(
	env: Env,
	headers: Headers,
	workspace: string,
	key: string,
	raw: unknown,
) {
	const parsed = notice.safeParse(raw);
	if (!parsed.success) {
		return Response.json(refused("invalid"));
	}
	const body = parsed.data;
	const { person } = body.to;
	const audience = headers.get("x-runtime-audience");
	if (
		!numberId.safeParse(workspace).success ||
		headers.get("x-runtime-workspace") !== workspace ||
		headers.get("x-runtime-owner") !== `mentor:${person}` ||
		headers.get("x-runtime-principal") !== `account:${person}` ||
		headers.get("x-runtime-generation") !== "1" ||
		(audience !== "PERSONAL" && audience !== "BOARD")
	) {
		return Response.json(refused("denied"));
	}
	if (key !== body.cause.id || key !== `${body.event.result}/${person}`) {
		return Response.json(refused("invalid"));
	}
	const name = await sha(JSON.stringify([workspace, person]));
	try {
		const mentor = env.MENTOR.getByName(name);
		return Response.json(await mentor.accept({ workspace, audience, generation: 1, body }));
	} catch {
		return new Response(null, { status: 503 });
	}
}

// The acknowledgement covers admission to the person's event stream. It does not confirm delivery.
export class Mentor extends DurableObject<Env> {
	async accept(entry: Entry) {
		const { cause } = entry.body;
		const index = `cause:${await sha(JSON.stringify([cause.source, cause.id]))}`;
		const digest = await sha(JSON.stringify(entry));
		return this.ctx.blockConcurrencyWhile(async () => {
			const { storage } = this.ctx;
			const previous = await storage.get<{ digest: string; position: number }>(index);
			if (previous) {
				return previous.digest === digest ? acknowledged(previous.position) : refused("conflict");
			}
			const position = ((await storage.get<number>("sequence")) ?? 0) + 1;
			const key = `event:${String(position).padStart(16, "0")}`;
			await storage.put({ sequence: position, [index]: { digest, position }, [key]: entry });
			return acknowledged(position);
		});
	}
}
