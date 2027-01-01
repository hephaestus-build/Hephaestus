import { DurableObject } from "cloudflare:workers";
// The receiver commits independently. The driver kills workerd before each first response.
export class Receiver extends DurableObject {
	record(kind: string, key: string, task: number) {
		const { kv } = this.ctx.storage;
		const attempts = kv.get<{ key: string; task: number }[]>(kind) ?? [];
		kv.put(kind, [...attempts, { key, task }]);
		return attempts.length === 0;
	}
	async inspect() {
		return Object.fromEntries(this.ctx.storage.kv.list<{ key: string; task: number }[]>());
	}
}
