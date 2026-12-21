import { ClipboardCheckIcon } from "lucide-react";
import type { ReactNode } from "react";

import {
	Empty,
	EmptyDescription,
	EmptyHeader,
	EmptyMedia,
	EmptyTitle,
} from "@/components/ui/empty";

/** A level opened for a group its page does not list, such as a stale address. */
export function NoSuchGroup() {
	return (
		<Empty variant="outlined">
			<EmptyHeader>
				<EmptyTitle>We could not find this practice group</EmptyTitle>
				<EmptyDescription>
					Check the link, or ask a workspace admin whether it is active in this workspace.
				</EmptyDescription>
			</EmptyHeader>
		</Empty>
	);
}

/**
 * A level opened for a group the page leaves out because nothing in it is reviewed: no practices
 * were added to it, or every one is switched off. Not a group that never applied to the work —
 * that one has practices, and they say so.
 */
export function GroupWithoutPractices() {
	return (
		<Empty variant="outlined">
			<EmptyHeader>
				<EmptyMedia variant="icon">
					<ClipboardCheckIcon />
				</EmptyMedia>
				<EmptyTitle>No reviewed practices</EmptyTitle>
				<EmptyDescription>
					Nothing in it is reviewed in this workspace, so there is nothing to show yet.
				</EmptyDescription>
			</EmptyHeader>
		</Empty>
	);
}

/**
 * The sentence that opens a level: a practice's why it matters, a group's description. Both levels
 * set it alike, in the body size and ink across the text column, so a group reads like its practices.
 */
export function LevelLead({ children }: { children: ReactNode }) {
	return <p className="max-w-2xl text-sm text-pretty break-words">{children}</p>;
}
