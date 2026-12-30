import {
	codeCitationLocator,
	DIFF_SIDE_LABELS,
} from "@/components/practice-vocabulary/evidence-source-defs";
import { isolated } from "~/lib/isolate-text";
import type { WorkComment } from "~/shared/review-context";

/**
 * Where a comment is on the work, as the provider would point to it: the summary comment, or the
 * file, and lines when it has them, of a comment on the changes.
 */
export function where(comment: WorkComment): string {
	if (comment.kind === "SUMMARY") {
		return "Summary comment";
	}
	if (comment.path === undefined) {
		if (comment.kind === "FILE_NOTE") {
			return "A file of the changes";
		}
		// A kind from a newer server says nothing that this build can trust about its place.
		return comment.kind === "LINE_NOTE" ? "A line of the changes" : "A comment on this work";
	}
	const path = isolated(comment.path);
	const { startLine, endLine, side } = comment;
	if (startLine === undefined) {
		return path;
	}
	const location = codeCitationLocator({ path, startLine, endLine });
	return side === "OLD" || side === "NEW" ? `${location} · ${DIFF_SIDE_LABELS[side]}` : location;
}
