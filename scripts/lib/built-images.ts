import { isSet } from "./env.ts";
import { asRecord, asString, parseJson } from "./json.ts";

const DIGEST = /^sha256:[a-f0-9]{64}$/u;

/**
 * The digests that `ci-images.yml` pushed in this run, by image name. A job that tests an image starts
 * this digest, so it does not wait for the tag that follows the scan. An image that is not in it was not
 * built by this run and has its commit tag already.
 */
export function builtImages(value: string | undefined): ReadonlyMap<string, string> {
	if (!isSet(value)) {
		return new Map();
	}
	return new Map(
		Object.entries(asRecord(parseJson(value), "built images")).map(([name, entry]) => {
			const digest = asString(entry, `built ${name} digest`);
			if (!DIGEST.test(digest)) {
				throw new Error(`invalid built ${name} digest`);
			}
			return [name, digest];
		}),
	);
}
