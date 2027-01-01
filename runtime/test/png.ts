import { createHash } from "node:crypto";

const data =
	"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/l9sAAAAASUVORK5CYII=";
const sha256 = createHash("sha256").update(Uint8Array.fromBase64(data)).digest("hex");
export const png = { mimeType: "image/png", data, sha256 } as const;
