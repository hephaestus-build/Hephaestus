import { DurableObject } from "cloudflare:workers";
import type { Pin } from "#src/contract/kit.ts";
import { start, equal } from "./schema.ts";
import { matches, type Signal, type Subscription } from "./signals.ts";
import { sha, type Env, type Binding } from "./transport.ts";

export const refused = (reason: string) => ({ ok: false, reason });
const status = (state: string) => ({ ok: true, value: { state } });
interface Registration {
	binding: Binding;
	pin: Pin;
	digest: string;
	stopped: boolean;
	started: boolean;
	terminal?: string;
}
function permits(binding: Binding, auth: Binding, op: string) {
	// An erasure can reach the runtime after Java has removed the original account.
	if (op === "erase" && auth.principal === "system") {
		return equal({ ...binding, principal: "system" }, auth);
	}
	return equal(binding, auth);
}
export class Run extends DurableObject<Env> {
	async inspect(auth: Binding, id: string, digest: string) {
		return this.ctx.blockConcurrencyWhile(async () => {
			const saved = await this.ctx.storage.get<Registration>("registration");
			if (!saved || saved.stopped || !equal(saved.binding, auth)) {
				return refused("denied");
			}
			const value = await this.ctx.storage.get<string>(`detail:${id}`);
			if (value === undefined || (await sha(value)) !== digest) {
				return refused("gone");
			}
			return { ok: true, value };
		});
	}
	async detail(id: string, text: string) {
		return this.ctx.blockConcurrencyWhile(async () => {
			if (await this.stopped()) {
				throw new Error("STOPPED");
			}
			const key = `detail:${id}`;
			const previous = await this.ctx.storage.get<string>(key);
			if (previous !== undefined && previous !== text) {
				throw new Error("WORKFLOW_FAILED");
			}
			await this.ctx.storage.put(key, text);
			return { id, digest: await sha(text) };
		});
	}
	async watch(type: string, w: Subscription) {
		return this.ctx.blockConcurrencyWhile(async () => {
			if (await this.stopped()) {
				throw new Error("STOPPED");
			}
			const events = await this.ctx.storage.list<Signal>({ prefix: "event:" });
			for (const s of events.values()) {
				if (matches(s, w)) {
					return s.event;
				}
			}
			await this.ctx.storage.put(`watch:${type}`, w);
			return null;
		});
	}
	async unwatch(type: string) {
		await this.ctx.storage.delete(`watch:${type}`);
	}
	async signal(instance: string, auth: Binding, s: Signal) {
		return this.ctx.blockConcurrencyWhile(async () => {
			const { storage } = this.ctx;
			const saved = await storage.get<Registration>("registration");
			if (!saved || !equal(saved.binding, auth) || saved.stopped) {
				return refused("denied");
			}
			const { pin } = saved;
			if (
				s.event.pin.work !== pin.work ||
				Date.parse(s.cause.at) <= Date.parse(pin.asOf) ||
				Date.parse(s.event.pin.asOf) <= Date.parse(pin.asOf) ||
				(s.event.kind === "revision") === (pin.revision === s.event.pin.revision)
			) {
				return refused("invalid");
			}
			const identity = `cause:${await sha(JSON.stringify([s.cause.source, s.cause.id]))}`;
			const digest = await sha(JSON.stringify(s));
			const prior = await storage.get<{ position: number; digest: string }>(identity);
			if (prior && prior.digest !== digest) {
				return refused("conflict");
			}
			const position = prior?.position ?? ((await storage.get<number>("sequence")) ?? 0) + 1;
			if (!prior) {
				if (saved.terminal !== undefined || position > 4096) {
					return refused("gone");
				}
				await storage.put({
					sequence: position,
					[identity]: { position, digest },
					[`event:${String(position).padStart(6, "0")}`]: s,
				});
			}
			const watchers = await storage.list<Subscription>({ prefix: "watch:" });
			for (const [key, w] of watchers) {
				if (!matches(s, w) || Date.now() > w.until) {
					continue;
				}
				const handle = await this.env.FLOW.get(instance);
				await handle.sendEvent({ type: key.slice(6), payload: s.event });
				await storage.delete(key);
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
		if (saved) {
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
	async erase(instance: string) {
		const { storage } = this.ctx;
		const deleted = await this.env.FLOW.deleteBatch([instance]);
		if (deleted.errors.some((e) => e.code !== 10_400)) {
			throw new Error("Erase failed");
		}
		await storage.transaction(async (tx) => {
			const keys = await tx.list();
			for (const key of keys.keys()) {
				await tx.delete(key);
			}
			await tx.put("erased", true);
		});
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
				if (existing && (existing.started || existing.stopped)) {
					return this.current(instance, existing);
				}
				const body = start.parse(JSON.parse(raw));
				if (!existing) {
					await storage.put("registration", {
						binding: auth,
						pin: body.pin,
						digest,
						stopped: false,
						started: false,
					});
				}

				try {
					await this.env.FLOW.create({ id: instance, params: { binding: auth, body } });
					await storage.put("registration", {
						binding: auth,
						pin: body.pin,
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
			} else if (!existing) {
				// An earlier start may still be in transit when Java retires its owner.
				if (op !== "status") {
					await storage.put("erased", true);
				}
				return status("absent");
			} else if (op !== "status") {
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
