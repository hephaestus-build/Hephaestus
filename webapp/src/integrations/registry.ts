import {
	CircleDotIcon,
	FileCodeIcon,
	FileTextIcon,
	FolderGit2Icon,
	GitPullRequestIcon,
	LayoutDashboardIcon,
	MessageSquareTextIcon,
	MessagesSquareIcon,
	ShapesIcon,
} from "lucide-react";
import { adapter as figma } from "@/integrations/figma/integration";
import { adapter as github } from "@/integrations/github/integration";
import { adapter as gitlab } from "@/integrations/gitlab/integration";
import { adapter as outline } from "@/integrations/outline/integration";
import { adapter as slack } from "@/integrations/slack/integration";
import type { Glyph, LibraryAdapter } from "./define-integration";

/** Only presentation is local. The connected tools declare kinds and capabilities. */
export const adapters: readonly LibraryAdapter[] = [github, gitlab, slack, outline, figma];

const icons = new Map<string, Glyph>([
	["scm.pull_request", GitPullRequestIcon],
	["scm.issue", CircleDotIcon],
	["scm.pull_request_review", MessageSquareTextIcon],
	["scm.file", FileCodeIcon],
	["scm.repository", FolderGit2Icon],
	["chat.thread", MessagesSquareIcon],
	["docs.document", FileTextIcon],
	["design.board", LayoutDashboardIcon],
]);

export function workGlyph(kind: string) {
	return icons.get(kind) ?? ShapesIcon;
}
