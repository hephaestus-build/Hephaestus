import { DurableObject } from "cloudflare:workers";

// After an erasure the object starts again this soon if the engine stopped meanwhile.
const soon = 10_000;
// An engine that runs this long after the start of the object has deleted what is older.
const surely = 600_000;
// This process. An isolate can make no random value before its first request.
let process: string | undefined;
const engine = () => (process ??= crypto.randomUUID());
// The engine that started the object after its erasure. Without one, no start is known yet.
interface Sweep {
	engine?: string;
	due: number;
}

/**
 * In a cluster, the engine keeps each write of an object in the state bucket. Its next start of the object
 * writes a snapshot of the present state and deletes everything older, some seconds later. An erased object
 * is never used again, so without a new start its old text stays in the bucket for good. The same holds for
 * an engine that stops before it deleted: thus an alarm starts the object again until one engine had the time.
 */
export class Erasable<E> extends DurableObject<E> {
	/**
	 * Deletes all and leaves one value. A delete of each key is not enough: the old text stays in the free
	 * pages of the database, and so in each snapshot. All writes are in one turn, so they become durable together.
	 */
	protected async clear(mark: string, value: unknown = true) {
		const { storage } = this.ctx;
		const deleted = storage.deleteAll();
		storage.kv.put(mark, value);
		storage.kv.put("sweep", { due: 0 } satisfies Sweep);
		await Promise.all([deleted, storage.setAlarm(Date.now() + soon)]);
	}
	/** Ends this instance, so that the next request starts the object again. */
	async leave() {
		await this.ctx.storage.sync();
		this.ctx.abort("ERASED");
	}
	async enter() {
		await this.started();
		await this.ctx.storage.sync();
	}
	private async started() {
		const { storage } = this.ctx;
		if (storage.kv.get<Sweep>("sweep")) {
			storage.kv.put("sweep", { engine: engine(), due: Date.now() + surely } satisfies Sweep);
			await storage.setAlarm(Date.now() + soon);
		}
	}
	/** Each alarm asks this first. True: the object is erased, and the alarm was for that. */
	protected async erased() {
		const { storage } = this.ctx;
		const sweep = storage.kv.get<Sweep>("sweep");
		if (!sweep) {
			return false;
		}
		if (sweep.engine !== engine()) {
			await this.started();
			if (sweep.engine === undefined) {
				// The instance that erased can still be this one. The engine repeats an alarm that did not end.
				await this.leave();
			}
		} else if (Date.now() < sweep.due) {
			await storage.setAlarm(sweep.due);
		} else {
			storage.kv.delete("sweep");
		}
		return true;
	}
}

/** Repeat this with each erase request: a lost answer can hide an engine that stopped in between. */
export async function forget(
	object: () => Pick<DurableObjectStub<Erasable<unknown>>, "enter" | "leave">,
) {
	try {
		await object().leave();
	} catch (error) {
		if (!String(error).includes("ERASED")) {
			throw error;
		}
	}
	await object().enter();
}
