import { DurableObject } from "cloudflare:workers";
import { start, equal } from "./schema.ts";
import { sha, type Env, type Binding } from "./transport.ts";

export const refused = (reason: string) => ({ ok: false, reason });
const status = (state: string) => ({ ok: true, value: { state } });
interface Registration {
	binding: Binding;
	digest: string;
	stopped: boolean;
	started: boolean;
	terminal?: string;
}
export class Run extends DurableObject<Env> {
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
	async accept(instance: string, auth: Binding, op: string, raw: string) {
		return this.ctx.blockConcurrencyWhile(async () => {
			const { storage } = this.ctx;
			if ((await storage.get("erased")) === true) {
				return op === "start" ? refused("gone") : status("absent");
			}
			const existing = await storage.get<Registration>("registration");
			if (existing && !equal(existing.binding, auth)) {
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
				if (!existing) {
					await storage.put("registration", {
						binding: auth,
						digest,
						stopped: false,
						started: false,
					});
				}
				const body = start.parse(JSON.parse(raw));
				try {
					await this.env.FLOW.create({ id: instance, params: { binding: auth, body } });
					await storage.put("registration", {
						binding: auth,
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
				return status("absent");
			} else if (op !== "status") {
				await storage.put("registration", { ...existing, stopped: true });
				if (op === "erase") {
					const deleted = await this.env.FLOW.deleteBatch([instance]);
					if (deleted.errors.some((e) => e.code !== 10_400)) {
						throw new Error("Erase failed");
					}
					await storage.put("erased", true);
					await storage.delete("registration");
					return status("absent");
				}
				return status("canceled");
			}
			return this.current(instance, existing);
		});
	}
}
