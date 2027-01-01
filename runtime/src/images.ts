import { z } from "zod";

const limit = 5 * 1024 * 1024;
export const reference = z.strictObject({
	mimeType: z.enum(["image/png", "image/jpeg"]),
	sha256: z.string().regex(/^[0-9a-f]{64}$/u),
});
const payload = reference.extend({
	data: z
		.string()
		.min(1)
		.max(4 * Math.ceil(limit / 3)),
});
type Payload = z.infer<typeof payload>;
export type ImageRef = z.infer<typeof reference>;
export interface ImageInput {
	ref: ImageRef;
	load: () => Promise<Payload | undefined>;
}

// Only the Java response can carry pixels. Pi, Workflow steps and scripts keep the reference.
export function stripImage(value: unknown, receive?: (image: Payload) => void) {
	if (typeof value !== "object" || value === null) {
		return;
	}
	const result = "result" in value ? value.result : value;
	if (typeof result !== "object" || result === null || !("image" in result)) {
		return;
	}
	const image = payload.parse(result.image);
	result.image = { mimeType: image.mimeType, sha256: image.sha256 };
	receive?.(image);
}

async function verified({ ref, load }: ImageInput) {
	const image = await load();
	if (!image || image.sha256 !== ref.sha256 || image.mimeType !== ref.mimeType) {
		return;
	}
	const bytes = Uint8Array.fromBase64(image.data, { lastChunkHandling: "strict" });
	const signature =
		image.mimeType === "image/png" ? [137, 80, 78, 71, 13, 10, 26, 10] : [255, 216, 255];
	if (bytes.length > limit || !signature.every((byte, i) => bytes[i] === byte)) {
		return;
	}
	const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", bytes)).toHex();
	if (digest === ref.sha256) {
		return { size: bytes.length, url: `data:${image.mimeType};base64,${image.data}` };
	}
}

// Open again under the same owner at the provider boundary. Never substitute newer pixels.
export async function withImages(
	messages: readonly unknown[],
	images: readonly ImageInput[],
	imageTokens?: number,
) {
	if (images.length === 0) {
		return messages;
	}
	const content = [];
	let remaining = limit;
	for (const image of images) {
		const label = `Image ${image.ref.sha256}`;
		if (imageTokens === undefined) {
			content.push({
				type: "text",
				text: `${label}: the model cannot read images. Report the gap.`,
			});
			continue;
		}
		let pixels;
		try {
			if (remaining > 0) {
				pixels = await verified(image);
			}
		} catch {
			// A refused or invalid image is a gap in the evidence.
		}
		if (!pixels || pixels.size > remaining) {
			content.push({ type: "text", text: `${label}: image unavailable. Report the gap.` });
			continue;
		}
		remaining -= pixels.size;
		content.push(
			{ type: "text", text: label },
			{ type: "image_url", image_url: { url: pixels.url } },
		);
	}
	return [...messages, { role: "user", content }];
}
