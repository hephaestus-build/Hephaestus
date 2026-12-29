import { cn } from "cn";
import type { ProviderCatalogGroup } from "@/stories/integrations/ProviderCatalog";
import { sampleFor } from "./Samples";
import g from "./Guide.module.css";
import s from "./Primer.module.css";

function part(
	page: string,
	name: string,
	hint: string,
	number: number,
	wide = false,
	variants: readonly number[] = [],
) {
	const primary = sampleFor(number);
	const examples = [primary, ...variants.map(sampleFor)];
	return {
		page,
		id: primary.id,
		name,
		hint,
		wide,
		sample: (
			<div className={cn(s.base, g.paper, s.stack)}>
				{examples.map((example) => (
					<div key={example.id}>{example.render("native")}</div>
				))}
			</div>
		),
	};
}
export const groups = [
	{
		name: "Primitives",
		hint: "Show an identity, state or value in a line of text.",
		parts: [
			part("State", "State", "Pair each state with its work kind and icon.", 6, true),
			part("Label", "Label", "Add a short role, category or visibility marker.", 276, true),
			part("Counter", "Counter", "Show a count next to its subject.", 275),
			part("Avatar", "Avatar", "Show the identity attached to an action.", 7),
			part("AvatarStack", "Avatar stack", "Show several participants together.", 201),
			part("Mark", "Mark", "Identify the provider when the context is clear.", 1),
			part("Timestamp", "Timestamp", "Display when an event happened.", 279, true),
			part("Code", "Code", "Distinguish code from the surrounding text.", 278),
			part("Button", "Button", "Run an action in the current view.", 273, true),
			part("Search", "Search", "Filter the labels in the current view.", 283, true),
			part("Link", "Link", "Open a verified destination.", 285, true),
			part(
				"KeyboardShortcut",
				"Keyboard shortcut",
				"Read a key combination or sequence in a keyboard hint.",
				277,
				true,
			),
			part("Progress", "Progress", "Show measured progress toward a total.", 280, true),
			part("Spinner", "Spinner", "Announce that a request is in progress.", 281, true),
			part("Skeleton", "Skeleton", "Reserve space for content while it loads.", 282, true),
		],
	},
	{
		name: "Components",
		hint: "Identify work, read a conversation and check its result.",
		parts: [
			part("IssueCard", "Issue card", "Show the type, labels and people on one issue.", 251, true),
			part(
				"RequestHeader",
				"Pull request header",
				"See who opened or merged a pull request and which branches changed.",
				311,
				true,
			),
			part(
				"Hovercard",
				"Hovercard",
				"Preview a work reference without leaving the current page.",
				252,
				true,
			),
			part(
				"SubIssues",
				"Sub-issues",
				"Expand the list of child issues and see which ones closed.",
				16,
				true,
			),
			part("Checklist", "Checklist", "Read completed and remaining tasks in Markdown.", 36, true),
			part(
				"Comment",
				"Comment",
				"Read a comment with the author, edit marker and reactions.",
				317,
				true,
			),
			part("Thread", "Thread", "Read the conversation at the exact line under review.", 231, true),
			part("Diff", "Diff", "Compare the old and new lines in a patch.", 230, true),
			part("Files", "Files", "Locate the files that changed and see which were viewed.", 236, true),
			part("Source", "Source", "Inspect source lines at a known revision.", 297, true),
			part(
				"Reviewers",
				"Reviewers",
				"Distinguish a request for review from a submitted review.",
				202,
				true,
			),
			part("MergeBox", "Merge box", "Explain what still blocks the merge.", 255, true),
			part("Queue", "Queue", "Track a merge group while the queue verifies it.", 258, true),
			part(
				"CheckRun",
				"Check run",
				"Read the result of a specific required or optional check.",
				25,
				true,
			),
			part("Workflow", "Workflow", "Identify a workflow run, event and head revision.", 26, true),
			part("Job", "Job", "Follow the steps of a job to the failing command.", 301, true),
			part("Log", "Log", "Read numbered log output around a failure.", 238, true),
			part("Annotation", "Annotation", "Show the line and message reported by a check.", 302, true),
			part(
				"Environment",
				"Environment",
				"Explain why a deployment is waiting and who can approve it.",
				303,
				true,
			),
			part(
				"Deployment",
				"Deployment",
				"Report what happened to a deployment in an environment.",
				27,
				true,
			),
			part(
				"Activity",
				"Activity",
				"Show who changed an issue or pull request and when.",
				161,
				true,
			),
			part(
				"Person",
				"Person",
				"Identify a person, team or app and their role in the work.",
				190,
				true,
			),
			part("Breadcrumb", "Breadcrumb", "Locate a file in its repository and branch.", 287, true),
			part("Commit", "Commit", "Inspect the subject, authors and short commit hash.", 22, true),
			part(
				"Branch",
				"Branch",
				"Identify a branch in a sentence or compare it with the default branch.",
				23,
				true,
				[286],
			),
			part("Discussion", "Discussion", "Read the topic and answer in a discussion.", 18, true),
			part("Release", "Release", "Read release details next to the tag.", 28, true),
			part("Milestone", "Milestone", "See the due date and progress toward a milestone.", 30, true),
			part("ProjectCard", "Project card", "Place an issue or draft in a project.", 31, true),
			part(
				"Alert",
				"Alert",
				"Explain a warning inside a comment or a condition that affects a whole page.",
				300,
				true,
				[312],
			),
			part(
				"EmptyState",
				"Empty state",
				"Explain why the reader sees an empty, private or unavailable view.",
				313,
				true,
			),
			part("IssueType", "Issue type", "Identify an organization’s issue type.", 289, true),
			part("RepositoryLabel", "Repository label", "Show labels chosen in a repository.", 290, true),
			part("DiffStat", "Diff stat", "Summarize additions and deletions in a change.", 237),
			part("Reaction", "Reaction", "Show how people reacted to a comment.", 35, true),
			part("Topic", "Topic", "Show a repository’s topics.", 288, true),
			part("Tabs", "Tabs", "Switch between unified and split views of a patch.", 284, true),
			part(
				"Mention",
				"Mention",
				"Identify a person or team by their GitHub handle in a comment.",
				219,
			),
			part(
				"Notification",
				"Notification",
				"Show the work and the reason it appeared in the GitHub inbox.",
				318,
				true,
			),
		],
	},
	{
		name: "Views",
		hint: "Follow an issue or pull request from the inbox to deployment.",
		parts: [
			part(
				"Conversation",
				"Conversation",
				"Read the description, reviews and merge requirements together.",
				254,
				true,
			),
			part(
				"FilesChanged",
				"Files changed",
				"Read the file tree, patches and line comments together.",
				306,
				true,
			),
			part("Checks", "Checks", "Trace a failed check from the workflow to the job log.", 308, true),
			part("IssueList", "Issue list", "Read the results of an issue search.", 309, true),
			part(
				"ProjectBoard",
				"Project board",
				"Compare issues and drafts by project status.",
				262,
				true,
			),
			part("Inbox", "Inbox", "See which notifications are unread and why they arrived.", 263, true),
			part(
				"Repository",
				"Repository",
				"Identify the repository and read its branch and file summary.",
				265,
				true,
			),
			part(
				"Timeline",
				"Timeline",
				"Follow the people and events that changed a pull request.",
				259,
				true,
			),
		],
	},
	{
		name: "In Hephaestus",
		hint: "Identify, preview and quote GitHub work in Hephaestus.",
		parts: [
			part(
				"Row",
				"Row",
				"Show a change with its author, checks and labels in a work list.",
				250,
				true,
			),
			part(
				"Reference",
				"Reference",
				"Use a short link to identify a pull request in a sentence.",
				212,
				true,
			),
			part(
				"Preview",
				"Preview",
				"Check the pull request and its latest results before you open it.",
				269,
				true,
			),
			part(
				"Evidence",
				"Evidence",
				"Read the lines, comment or log that support a review.",
				242,
				true,
			),
		],
	},
] satisfies readonly ProviderCatalogGroup[];
