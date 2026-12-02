// Usage: node scripts/pull-images.ts <image reference>...
//
// Pulls each image, and reads it again after a transient registry failure (`retryRegistryRead`): a
// dropped ghcr.io connection failed a merge group's sandbox qualification before it judged anything.
// A changed digest or a refused login stops at once.
import { output } from "./lib/process.ts";
import { retryRegistryRead } from "./lib/registry.ts";

const references = process.argv.slice(2);
if (references.length === 0 || references.some((reference) => reference === "")) {
	throw new Error("Usage: node scripts/pull-images.ts <image reference>...");
}
for (const reference of references) {
	await retryRegistryRead(reference, async () => output("docker", ["pull", "--quiet", reference]));
	console.log(`Pulled ${reference}`);
}
