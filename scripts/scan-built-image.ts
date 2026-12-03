/**
 * The build gate's scan of one image it just pushed: Trivy, the Java runtime and, for the server image, its web app,
 * judged under the release vulnerability policy (`lib/image-scan.ts`). Writes the reports into `<directory>`.
 * Exits 1 when the policy refuses the image or the scan cannot complete.
 *
 * usage: scan-built-image <image> <platform> <digest> <repository> <directory>
 */
import { scanAll } from "./lib/image-scan.ts";

const [image = "", platform = "", digest = "", repository = "", directory = ""] =
	process.argv.slice(2);
if ([image, platform, digest, repository, directory].includes("")) {
	throw new Error("usage: scan-built-image <image> <platform> <digest> <repository> <directory>");
}
const [outcome] = await scanAll(
	[{ image, reference: `${repository}@${digest}`, digest, repository }],
	directory,
	{ annotate: true, platform, continueOnError: true, requireWebApp: true, pinned: true },
);
if (outcome?.passed !== true) {
	process.exitCode = 1;
}
