import { ItemReference } from "@/integrations/items/ItemReference";
import type { ProviderCatalogGroup } from "@/stories/integrations/ProviderCatalog";
import { parts, type PartName } from "./parts";
import { Sample } from "./PartStage";
import { referenceExample } from "./reference-fixtures";
import { samples } from "./samples";
import styles from "./Catalogue.module.css";

const levels = {
	Reference: "short",
	Row: "rich",
	Preview: "preview",
	Evidence: "evidence",
} as const;
function part(page: PartName, name: string, wide = false, ...variants: PartName[]) {
	const { id, hint } = parts[page];
	return {
		page,
		id,
		name,
		hint,
		wide,
		sample: (
			<div className={styles.sample}>
				{(page === "Reference" || page === "Row" || page === "Preview" || page === "Evidence") && (
					<ItemReference {...referenceExample(levels[page])} interactive={false} />
				)}
				{[page, ...variants].map((key) => (
					<Sample key={key} name={key}>
						{samples[key]}
					</Sample>
				))}
			</div>
		),
	};
}
export const groups = [
	{
		name: "Primitives",
		hint: "Choose a mark, label, text style or control.",
		parts: [
			part("Avatar", "Avatar"),
			part("AvatarStack", "Avatar stack"),
			part("Badge", "Badge"),
			part("Button", "Button"),
			part("Code", "Code"),
			part("ColorPalette", "Color palette", true),
			part("Counter", "Counter"),
			part("EditorHeading", "Editor heading"),
			part("Highlight", "Highlight", false, "SearchHighlight"),
			part("KeyboardShortcut", "Keyboard shortcut"),
			part("Kind", "Kind"),
			part("LiveSelection", "Live selection"),
			part("Mark", "Mark"),
			part("Placeholder", "Placeholder", false, "PlaceholderText"),
			part("Presence", "Presence"),
			part("Progress", "Progress"),
			part("Rule", "Rule"),
			part("Surface", "Surface"),
			part("Switch", "Switch"),
			part("Text", "Text"),
			part("TextColor", "Text color"),
			part("Timestamp", "Timestamp"),
		],
	},
	{
		name: "People",
		hint: "Identify the workspace, contributors and people mentioned in a document.",
		parts: [
			part("Byline", "Byline"),
			part("Contributors", "Contributors", true),
			part("Mention", "Mention"),
			part("TeamLogo", "Team logo"),
		],
	},
	{
		name: "Work",
		hint: "Show the document, its metadata or the template it came from.",
		parts: [
			part("DocumentCard", "Document card", true, "DocumentPreview"),
			part("DocumentMention", "Document mention"),
			part("DocumentMeta", "Document meta", true),
			part("DocumentStats", "Document stats", true),
			part("Template", "Template", true),
		],
	},
	{
		name: "Conversation",
		hint: "Follow a discussion from the first comment to its resolution.",
		parts: [
			part("Comment", "Comment", true, "CommentDraft", "CommentDrawer"),
			part("Reaction", "Reaction"),
			part("Thread", "Thread", true),
			part("ThreadMenu", "Thread menu"),
		],
	},
	{
		name: "Content",
		hint: "Read links, excerpts and editor blocks in context.",
		parts: [
			part("CodeBlock", "Code block", true),
			part("CollectionHeading", "Collection heading"),
			part("CollectionIcon", "Collection icon"),
			part("DataTable", "Data table", true),
			part("DocumentLink", "Document link", true),
			part("FileAttachment", "File attachment", true),
			part("Formatting", "Formatting", true),
			part("PageIcon", "Page icon"),
			part("Passage", "Passage", true),
			part("ReadingTime", "Reading time"),
			part("TableTools", "Table tools", true),
			part("TodoList", "To-do list"),
			part("ToggleBlock", "Toggle block"),
		],
	},
	{
		name: "Status",
		hint: "Show current document state, progress and notices.",
		parts: [
			part("Alert", "Alert", true),
			part("DocumentNotice", "Document notice", true),
			part("DocumentStatus", "Document status"),
			part("ListState", "List state"),
			part("Offline", "Offline"),
			part("TaskCount", "Task count"),
			part("Toast", "Toast"),
			part("UnreadBadge", "Unread badge"),
		],
	},
	{
		name: "Navigation",
		hint: "Find a collection, page or command.",
		parts: [
			part("Backlinks", "Backlinks"),
			part("Breadcrumb", "Breadcrumb", true),
			part("CollectionTree", "Collection tree", true),
			part("CommandMenu", "Command menu", true),
			part("Contents", "Contents"),
			part("DocumentCommands", "Document commands", true),
			part("FindDocument", "Find document", true),
			part("NoticeMenu", "Notice menu"),
			part("PageTools", "Page tools", true),
			part("PinnedDocuments", "Pinned documents", true),
			part("RevisionCommands", "Revision commands"),
			part("ShareSettings", "Share settings", true),
			part("TemplatePicker", "Template picker", true),
			part("WorkspaceSidebar", "Workspace sidebar", true),
		],
	},
	{
		name: "Activity",
		hint: "Follow edits and notifications in order.",
		parts: [
			part("ChangePosition", "Change position"),
			part("HistoryLine", "History line"),
			part("Notification", "Notification", true),
			part("RecordedEvent", "Recorded event"),
			part("RevisionDiff", "Revision diff", true),
		],
	},
	{
		name: "Views",
		hint: "Read a page with its sidebar, compare revisions or set sharing permissions.",
		parts: [
			part("CommentedPage", "Commented page", true),
			part("CompareVersions", "Compare versions", true),
			part("DocumentExcerpt", "Document excerpt", true),
			part("DocumentLibrary", "Document library", true),
			part("DocumentPage", "Document page", true),
			part("Insights", "Insights", true),
			part("MobileComments", "Mobile comments", true),
			part("PublicAccess", "Public access", true),
			part("RevisionHistory", "Revision history", true),
			part("Sharing", "Sharing", true),
			part("Workspace", "Workspace", true),
		],
	},
	{
		name: "In Hephaestus",
		hint: "Refer to an Outline document in a sentence, a work list, a preview or a passage.",
		parts: [
			part("Reference", "Reference", true),
			part("Row", "Row", true),
			part("Preview", "Preview", true),
			part("Evidence", "Evidence", true),
		],
	},
] satisfies readonly ProviderCatalogGroup[];
