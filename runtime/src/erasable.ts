import { DurableObject } from "cloudflare:workers";

/**
 * In a cluster, the engine keeps each write of an object in the state bucket. Its next start of the object
 * writes a snapshot of the present state and deletes everything older. An erased object is never used
 * again, so without a new start its old text stays in the bucket for good.
 */
export class Erasable<E> extends DurableObject<E> {
	/**
	 * Deletes all and leaves one value. A delete of each key is not enough: the old text stays in the free
	 * pages of the database, and so in each snapshot. Both writes are in one turn, so they become durable together.
	 */
	protected async clear(mark: string, value: unknown = true) {
		const deleted = this.ctx.storage.deleteAll();
		this.ctx.storage.kv.put(mark, value);
		await deleted;
	}
	/** Ends this instance, so that the next request starts the object again. */
	async leave() {
		await this.ctx.storage.sync();
		this.ctx.abort("ERASED");
	}
	async enter() {
		await this.ctx.storage.sync();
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
