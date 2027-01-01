import { z } from "zod";
import type { Pin } from "#src/contract/kit.ts";
import { Erasable } from "./erasable.ts";
import { start, equal, type ReviewStart, type TextStart } from "./schema.ts";
import { matches, type Signal, type Subscription } from "./signals.ts";
import { javaRequest, sha, type Env, type Binding } from "./transport.ts";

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
function hasStartedOrStopped(registration: Registration) {
	return registration.started || registration.stopped;
}
function alreadyExists(error: unknown) {
	return error instanceof Error && /already exists/iu.test(error.message);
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

type Arrival = Signal & { receivedAt: number };

export class Run extends Erasable<Env> {
	async watch(w: Subscription) {
		return this.ctx.blockConcurrencyWhile(async () => {
			const saved = await this.ctx.storage.get<Registration>("registration");
			if (
				!saved ||
				saved.stopped ||
				saved.terminal !== undefined ||
				!saved.pin ||
				saved.binding.workspace !== w.workspace ||
				saved.binding.run !== w.run
			) {
				throw new Error("STOPPED");
			}
			const events = await this.ctx.storage.list<Arrival>({ prefix: "event:" });
			for (const s of events.values()) {
				if (s.receivedAt <= w.until && matches(s, w)) {
					return s.event;
				}
			}
			const { binding } = saved;
			const registered = await javaRequest(
				this.env,
				{ ...binding, owner: `run:${binding.run}` },
				"watch",
				w.step,
				{
					owner: { kind: "run", id: binding.run },
					step: w.step,
					cause: w.cause,
					until: new Date(w.until).toISOString(),
					selector: await sha(JSON.stringify([w.thread, w.author])),
				},
			);
			if (!registered.ok) {
				throw new Error(registered.reason);
			}
			z.strictObject({ registered: z.literal(true) }).parse(registered.value);
			return null;
		});
	}

	async reached(instance: string, auth: Binding, step: string) {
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
				await handle.sendEvent({ type: step, payload: { kind: "timeout" } });
				await this.ctx.storage.put(receipt, true);
			}
			return { ok: true, value: { position: 0 } };
		});
	}
	async signal(instance: string, auth: Binding, s: Signal) {
		return this.ctx.blockConcurrencyWhile(async () => {
			const { storage } = this.ctx;
			const saved = await storage.get<Registration>("registration");
			if (!saved || !equal(saved.binding, auth) || saved.stopped) {
				return refused("denied");
			}
			const { pin } = saved;
			if (invalidSignal(pin, s)) {
				return refused("invalid");
			}
			const identity = `cause:${await sha(JSON.stringify([s.cause.source, s.cause.id]))}`;
			const digest = await sha(JSON.stringify(s));
			const prior = await storage.get<{ position: number; digest: string; receivedAt: number }>(
				identity,
			);
			if (prior && prior.digest !== digest) {
				return refused("conflict");
			}
			const receivedAt = prior?.receivedAt ?? Date.now();
			const position = prior?.position ?? ((await storage.get<number>("sequence")) ?? 0) + 1;
			if (!prior) {
				if (saved.terminal !== undefined || position > 4096) {
					return refused("gone");
				}
				await storage.put({
					sequence: position,
					[identity]: { position, digest, receivedAt },
					[`event:${String(position).padStart(6, "0")}`]: { ...s, receivedAt },
				});
			}
			if (s.event.kind !== "checks") {
				const selector =
					s.event.kind === "revision"
						? "revision"
						: await sha(JSON.stringify([s.thread, s.author]));
				const reached = await javaRequest(
					this.env,
					{ ...auth, owner: `run:${auth.run}` },
					"reach",
					identity,
					{
						owner: { kind: "run", id: auth.run },
						id: identity,
						at: s.cause.at,
						selector,
					},
				);
				if (!reached.ok) {
					return refused(reached.reason);
				}
				const { steps } = z
					.strictObject({ steps: z.array(z.string().regex(/^[0-9a-f]{64}$/u)) })
					.parse(reached.value);
				for (const step of steps) {
					const receipt = `reached:${step}`;
					if ((await storage.get<boolean>(receipt)) === true) {
						continue;
					}
					const handle = await this.env.FLOW.get(instance);
					await handle.sendEvent({ type: step, payload: s.event });
					await storage.put(receipt, true);
				}
			}
			return { ok: true, value: { position } };
		});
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
				const digest = await sha(raw);
				if (existing && existing.digest !== digest) {
					return refused("conflict");
				}
				if (existing && hasStartedOrStopped(existing)) {
					return this.current(instance, existing);
				}
				const body = start.parse(JSON.parse(raw));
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
					if (!existing || !alreadyExists(error)) {
						throw error;
					}
				}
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
