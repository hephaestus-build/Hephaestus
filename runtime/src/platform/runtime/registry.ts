import { z } from "zod";
import type { Pin } from "#src/reviews/workflows/contract/kit.ts";
import type { Signal, Reached } from "../../reviews/runs/signals.ts";
import { Erasable } from "./erasable.ts";
import { start, equal, type ReviewStart, type TextStart } from "./schema.ts";
import { permission, startDigest } from "./start.ts";
import { javaRequest, type Env, type Binding } from "./transport.ts";

export const refused = (reason: string) => ({ ok: false, reason });
const AFTER_END = 7 * 86_400_000;
const status = (state: string) => ({ ok: true, value: { state } });
interface Registration {
	binding: Binding;
	/** Absent for a text run, which reads no work and takes no event. */
	pin?: Pin;
	digest: string;
	stopped: boolean;
	started: boolean;
	terminal?: string;
	/** The time limit removed all other state. */
	expired?: boolean;
}
function permits(binding: Binding, auth: Binding, op: string) {
	// An erasure can reach the runtime after Java has removed the original account.
	if (op === "erase" && auth.principal === "system") {
		return equal({ ...binding, principal: "system" }, auth);
	}
	return equal(binding, auth);
}
/** The evidence that a run reads. A text run reads none. */
function pinOf(body: ReviewStart | TextStart): Pin | undefined {
	return body.mode === "text" ? undefined : body.pin;
}

function invalidSignal(pin: Pin | undefined, s: Signal) {
	return (
		!pin ||
		s.event.pin.work !== pin.work ||
		Date.parse(s.cause.at) <= Date.parse(pin.asOf) ||
		Date.parse(s.event.pin.asOf) <= Date.parse(pin.asOf) ||
		(s.event.kind === "revision") === (pin.revision === s.event.pin.revision)
	);
}

export class Run extends Erasable<Env> {
	async reached(instance: string, auth: Binding, { step, payload }: Reached) {
		return this.ctx.blockConcurrencyWhile(async () => {
			const saved = await this.ctx.storage.get<Registration>("registration");
			if (
				!saved ||
				!equal(saved.binding, auth) ||
				saved.stopped ||
				!saved.pin ||
				saved.terminal !== undefined
			) {
				return refused("gone");
			}
			const receipt = `reached:${step}`;
			if ((await this.ctx.storage.get<boolean>(receipt)) !== true) {
				const handle = await this.env.FLOW.get(instance);
				await handle.sendEvent({ type: step, payload });
				await this.ctx.storage.put(receipt, true);
			}
			return { ok: true, value: { position: 0 } };
		});
	}
	async signal(auth: Binding, s: Signal) {
		const saved = await this.ctx.storage.get<Registration>("registration");
		if (!saved || !equal(saved.binding, auth) || saved.stopped || saved.terminal !== undefined) {
			return refused("denied");
		}
		if (invalidSignal(saved.pin, s)) {
			return refused("invalid");
		}
		const { cause, event } = s;
		const selector =
			event.kind === "revision"
				? "revision"
				: { thread: z.string().parse(s.thread), author: z.string().parse(s.author) };
		// Java saves the first winner with its delivery and retries reached until acknowledgment.
		const accepted = await javaRequest(
			this.env,
			{ ...auth, owner: `run:${auth.run}` },
			"reach",
			cause.id,
			{
				owner: { kind: "run", id: auth.run },
				id: cause.id,
				at: cause.at,
				selector,
				payload: event,
			},
		);
		if (!accepted.ok) {
			return refused(accepted.reason);
		}
		z.strictObject({ steps: z.array(z.string().regex(/^[0-9a-f]{64}$/u)) }).parse(accepted.value);
		return { ok: true, value: { position: 0 } };
	}
	async stopped() {
		const saved = await this.ctx.storage.get<Registration>("registration");
		return saved?.stopped ?? true;
	}

	async finish(terminal: string) {
		const saved = await this.ctx.storage.get<Registration>("registration");
		if (saved && saved.terminal === undefined) {
			await this.ctx.storage.setAlarm(Date.now() + AFTER_END);
			await this.ctx.storage.put("registration", { ...saved, terminal });
		}
	}

	async current(instance: string, existing: Registration) {
		if (existing.terminal !== undefined) {
			return status(existing.terminal);
		}
		if (existing.stopped) {
			return status("canceled");
		}
		const handle = await this.env.FLOW.get(instance);
		const state = await handle.status();
		switch (state.status) {
			case "complete": {
				return status(state.output === "failed" ? "failed" : "finished");
			}
			case "errored": {
				return status("failed");
			}
			case "terminated": {
				return status("canceled");
			}
			case "queued":
			case "waiting": {
				return status(state.status);
			}
			case "paused":
			case "rollingBack":
			case "running":
			case "unknown":
			case "waitingForPause": {
				return status("running");
			}
		}
	}
	/** Ends the workflow and removes all that it holds. */
	private async drop(instance: string) {
		// The engine ends only a live instance after it deletes the state. This also ends a finished one.
		try {
			await this.env.INSTANCES.getByName(instance).abort();
		} catch {
			// The next request starts the empty object, and tells whether this one failed.
		}
		const deleted = await this.env.FLOW.deleteBatch([instance]);
		if (deleted.errors.some((e) => e.code !== 10_400)) {
			throw new Error("Erase failed");
		}
	}
	async erase(instance: string) {
		await this.drop(instance);
		await this.clear("erased");
	}
	/** The alarm erases this execution at its retention limit. Java delivers workflow deadlines. */
	override async alarm() {
		if (await this.erased()) {
			return;
		}
		const { storage } = this.ctx;
		const instance = this.ctx.id.name;
		const expired = await this.ctx.blockConcurrencyWhile(async () => {
			const saved = await storage.get<Registration>("registration");
			if (!saved || saved.expired === true || instance === undefined) {
				return false;
			}
			// The engine gives up an alarm that fails several times.
			await storage.setAlarm(Date.now() + 3_600_000);
			const { value } = await this.current(instance, saved);
			if (["queued", "running", "waiting"].includes(value.state)) {
				return false;
			}
			const terminal = value.state;
			await this.drop(instance);
			await this.clear("registration", { ...saved, stopped: true, terminal, expired: true });
			return true;
		});
		if (expired) {
			// The engine repeats an alarm that did not end. That start removes the old text from the state bucket.
			await this.leave();
		}
	}
	private async begin(instance: string, auth: Binding, raw: string, existing?: Registration) {
		const { storage } = this.ctx;
		const body = start.parse(JSON.parse(raw));
		const digest = await startDigest(body);
		if (existing && existing.digest !== digest) {
			return refused("conflict");
		}
		if (existing && (existing.started || existing.stopped)) {
			return this.current(instance, existing);
		}
		if (body.mode !== "text") {
			const reply = await javaRequest(
				this.env,
				{ ...auth, owner: `run:${auth.run}` },
				"start",
				digest,
				{ owner: { kind: "run", id: auth.run }, digest },
			);
			if (!reply.ok) {
				return refused(reply.reason);
			}
			const decision = permission.parse(reply.value);
			if (!decision.accepted) {
				return decision.outcome ? status(decision.outcome) : refused("gone");
			}
		}
		const pin = pinOf(body);
		if (!existing) {
			await storage.put("registration", {
				binding: auth,
				pin,
				digest,
				stopped: false,
				started: false,
			});
		}

		try {
			await this.env.FLOW.create({ id: instance, params: { binding: auth, body } });
			await storage.put("registration", {
				binding: auth,
				pin,
				digest,
				stopped: false,
				started: true,
			});
			return status("queued");
		} catch (error) {
			if (!existing || !(error instanceof Error && /already exists/iu.test(error.message))) {
				throw error;
			}
		}
		return this.current(instance, existing);
	}
	async accept(instance: string, auth: Binding, op: string, raw: string) {
		return this.ctx.blockConcurrencyWhile(async () => {
			const { storage } = this.ctx;
			if ((await storage.get("erased")) === true) {
				return op === "start" ? refused("gone") : status("absent");
			}
			const existing = await storage.get<Registration>("registration");
			if (existing && !permits(existing.binding, auth, op)) {
				return refused("denied");
			}
			if (op === "start") {
				return this.begin(instance, auth, raw, existing);
			} else if (!existing) {
				// An earlier start may still be in transit when Java retires its owner.
				if (op !== "status") {
					await storage.put("erased", true);
				}
				return status("absent");
			} else if (op !== "status") {
				if (!existing.stopped && existing.terminal === undefined) {
					await storage.setAlarm(Date.now() + AFTER_END);
				}
				await storage.put("registration", { ...existing, stopped: true });
				if (op === "erase") {
					await this.erase(instance);
					return status("absent");
				}
				return status("canceled");
			}
			return this.current(instance, existing);
		});
	}
}
