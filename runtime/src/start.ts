import { z } from "zod";

export const permission = z.strictObject({
	accepted: z.boolean(),
	outcome: z.enum(["finished", "failed", "canceled"]).optional(),
});
// RuntimeProtocol.digest sorts object keys and prefixes each token with its UTF-8 byte length.
export async function startDigest(body: unknown) {
	const encoder = new TextEncoder();
	const chunks: Uint8Array[] = [];
	function token(text: string) {
		const bytes = encoder.encode(text);
		const length = new Uint8Array(4);
		new DataView(length.buffer).setUint32(0, bytes.length);
		chunks.push(length, bytes);
	}
	function add(value: unknown) {
		if (Array.isArray(value)) {
			token("[");
			for (const item of value) {
				add(item);
			}
			token("]");
		} else if (value !== null && typeof value === "object") {
			token("{");
			for (const key of Object.keys(value).toSorted()) {
				token(key);
				add(Reflect.get(value, key));
			}
			token("}");
		} else {
			token(JSON.stringify(value));
		}
	}
	add(body);
	const bytes = new Uint8Array(chunks.reduce((sum, c) => sum + c.length, 0));
	let offset = 0;
	for (const chunk of chunks) {
		bytes.set(chunk, offset);
		offset += chunk.length;
	}
	return new Uint8Array(await crypto.subtle.digest("SHA-256", bytes)).toHex();
}
