import { useState } from "react";
import { InlineLink } from "@/components/ui/inline-link";
import { Input } from "@/components/ui/input";
import { Kind } from "@/integrations/outline/components/Kind";
import { Surface } from "@/integrations/outline/components/Surface";
import { formatNumber } from "@/lib/numbers";
import * as glyphs from "./glyphs";
import { Guide, Example } from "./Guide";
import { sources } from "./sources";
import { iconSize } from "./tokens";
import styles from "./Catalogue.module.css";

const meanings: Readonly<Record<string, string>> = {
	AcademicCap: "Education collection",
	AlignCenter: "Center text",
	AlignFullWidth: "Use full width",
	AlignImageCenter: "Center an image",
	AlignImageLeft: "Float an image left",
	AlignImageRight: "Float an image right",
	AlignLeft: "Align text left",
	AlignRight: "Align text right",
	Archive: "Archived work",
	Arrow: "Direction of travel",
	Attachment: "Attach a file",
	Back: "Go back",
	Beaker: "Experiment collection",
	Bicycle: "Cycling collection",
	Billing: "Billing settings",
	BlockQuote: "Quote a passage",
	Bold: "Bold text",
	Bookmark: "Save for later",
	Bookmarked: "Already saved",
	Browser: "Browser window",
	Bug: "Bug reports",
	BuildingBlocks: "Components collection",
	BulletedList: "Start a bulleted list",
	Calendar: "Calendar date",
	Camera: "Capture a picture",
	CaretDown: "Open a menu",
	CaretUp: "Close a menu",
	Carrot: "Food collection",
	CaseSensitive: "Match case",
	Checkbox: "Open task",
	Checked: "Completed task",
	Checkmark: "Selected option",
	Clock: "Time of change",
	Close: "Dismiss",
	Cloud: "Cloud service",
	Code: "Code block",
	Coins: "Finance collection",
	Collapse: "Collapse a section",
	Collapsed: "Closed branch",
	Collection: "Closed collection",
	CollectionExpanded: "Open collection",
	Comment: "Thread or reply",
	Copy: "Copy to clipboard",
	Cross: "Remove an item",
	Database: "Database collection",
	Digital: "Technology collection",
	Disclosure: "Open a submenu",
	Disconnected: "Connection lost",
	Document: "Document",
	Done: "Mark complete",
	Download: "Download a file",
	Drafts: "Unpublished drafts",
	Duplicate: "Make a copy",
	Edit: "Edit a document",
	Email: "Email invitation",
	Embed: "Embed a resource",
	EmptyDocument: "Empty document",
	Expanded: "Open branch",
	Export: "Export a file",
	Eye: "Views and reading time",
	Feedback: "Send feedback",
	Flame: "Popular work",
	Folder: "Folder collection",
	Globe: "Public access",
	GoTo: "Follow a destination",
	Graph: "Analytics",
	Group: "Permission group",
	Grow: "Increase size",
	Hashtag: "Tag or heading link",
	Heading1: "First heading",
	Heading2: "Second heading",
	Heading3: "Third heading",
	Heading4: "Fourth heading",
	Hidden: "Hidden content",
	Highlight: "Highlight text",
	History: "Revision history",
	Home: "Workspace home",
	HorizontalRule: "Insert a divider",
	IceCream: "Dessert collection",
	Image: "Insert an image",
	Import: "Import documents",
	Indent: "Indent a list",
	Info: "Information notice",
	Input: "Template field",
	InsertAbove: "Insert a row above",
	InsertBelow: "Insert a row below",
	InsertLeft: "Insert a column on the left",
	InsertRight: "Insert a column on the right",
	Internet: "Web address",
	Italic: "Italic text",
	Journal: "Closed journal",
	JournalExpanded: "Open journal",
	Key: "Access key",
	Keyboard: "Keyboard shortcuts",
	Leaf: "Nature collection",
	Library: "Library collection",
	LightBulb: "Tip or idea",
	Lightning: "Quick action",
	Link: "Copy or insert a link",
	Logout: "Sign out",
	MarkAsRead: "Mark notification as read",
	Math: "Math expression",
	Menu: "Main menu",
	Moon: "Dark appearance",
	More: "More actions",
	Move: "Move a document",
	NewDocument: "Create a document",
	Next: "Next result",
	Notepad: "Notes collection",
	Open: "Open separately",
	OrderedList: "Start a numbered list",
	Outdent: "Reduce list indentation",
	PDF: "PDF file",
	Padlock: "Restricted access",
	PageBreak: "Insert a page break",
	Palette: "Text and background colors",
	Pin: "Pin to a collection",
	Plane: "Travel collection",
	Plus: "Add an item",
	Print: "Print a document",
	PrivateCollection: "Private collection",
	Profile: "Personal profile",
	Promote: "Promote a document",
	Publish: "Publish a draft",
	QuestionMark: "Unknown state",
	Ramen: "Meals collection",
	Reaction: "React to a comment",
	Regex: "Use a regular expression",
	Replace: "Replace text",
	Resolve: "Resolve a thread",
	Restore: "Restore an earlier version",
	Return: "Return key",
	Search: "Find a document",
	ServerRack: "Infrastructure collection",
	Settings: "Settings",
	Shapes: "Design collection",
	Shield: "Security settings",
	Shrink: "Reduce size",
	Shuffle: "Shuffle items",
	Sidebar: "Toggle the sidebar",
	Smiley: "Choose an emoji",
	SortAlphabetical: "Sort A to Z",
	SortAlphabeticalReverse: "Sort Z to A",
	SortAscending: "Sort in ascending order",
	SortDescending: "Sort in descending order",
	SortManual: "Manual order",
	Sparkles: "AI action",
	Split: "Split view",
	Sport: "Sports collection",
	Starred: "Starred page",
	Strikethrough: "Strike through text",
	Subscribe: "Subscribe to changes",
	Summary: "Document summary",
	Sun: "Light appearance",
	Table: "Insert a table",
	TableColumnsDistribute: "Distribute column widths",
	TableHeaderColumn: "Toggle the header column",
	TableHeaderRow: "Toggle the header row",
	TableMergeCells: "Merge selected cells",
	TableOfContents: "Page contents",
	TableSplitCells: "Split merged cells",
	Target: "Goals collection",
	Team: "Workspace team",
	Terminal: "Terminal command",
	TextWrap: "Wrap long lines",
	ThumbsDown: "Negative reaction",
	ThumbsUp: "Positive reaction",
	TodoList: "Start a task list",
	Tools: "Tools collection",
	Trash: "Trash",
	Truck: "Delivery collection",
	Unlink: "Remove a link",
	Unpublish: "Return to drafts",
	Unstarred: "Add a star",
	Unsubscribe: "Stop receiving updates",
	User: "Workspace member",
	UserAdd: "Invite a member",
	UserRemove: "Remove a member",
	Vehicle: "Transport collection",
	Warning: "Warning notice",
	Webhooks: "Webhook settings",
	ZoomIn: "Zoom in",
	ZoomOut: "Zoom out",
} satisfies Record<keyof typeof glyphs, string>;

// The same path can have a different role in a destructive command or a colored collection.
function role(name: string) {
	switch (name) {
		case "Starred": {
			return "Star";
		}
		case "Trash":
		case "Archive":
		case "Drafts":
		case "Eye":
		case "Clock": {
			return "Secondary";
		}
		case "Disconnected":
		case "Warning": {
			return "Alert";
		}
		case "Link":
		case "GoTo": {
			return "Link";
		}
		default: {
			return "Text";
		}
	}
}
const entries = Object.entries(glyphs).map(([name, Icon]) => {
	const purpose = meanings[name];
	const color = role(name);
	return { name, Icon, purpose, color, search: [name, purpose, color].join(" ").toLowerCase() };
});

const sizes = [
	iconSize.tiny,
	iconSize.disclosure,
	iconSize.metadata,
	iconSize.action,
	iconSize.regular,
	iconSize.brand,
	iconSize.title,
];

export function Icons() {
	const [query, setQuery] = useState("");
	const term = query.trim().toLowerCase();
	const results = entries.filter((item) => item.search.includes(term));
	return (
		<Guide>
			<p>
				Find a glyph by name, purpose or color. Each pair shows the same 24 px icon in light and
				dark themes. Most icons inherit the text color. A command or a collection can set its own
				color. See{" "}
				<InlineLink external href={sources.icons} tone="prose">
					Outline Icons
				</InlineLink>{" "}
				for the original paths.
			</p>
			<div className={styles.tools}>
				<Input
					type="search"
					aria-label="Find an Outline icon"
					placeholder="Find an icon by name, use or color"
					value={query}
					onValueChange={setQuery}
				/>
				<span role="status">
					{results.length === 0
						? "No matching icons"
						: `${formatNumber(results.length)} of ${formatNumber(entries.length)}`}
				</span>
			</div>
			<ul className={styles.icons}>
				{results.map(({ name, Icon, purpose, color }) => (
					<li key={name}>
						<div className={styles.pair} aria-hidden>
							{["light", "dark"].map((theme) => (
								<div key={theme} className={theme}>
									<Surface register="native">
										<span className={styles.swatch} data-color={color}>
											<Icon size={iconSize.regular} />
										</span>
									</Surface>
								</div>
							))}
						</div>
						<strong>{name}</strong>
						<span>{purpose}</span>
						<small>{color}</small>
					</li>
				))}
			</ul>
			<h3>Sizes and work kinds</h3>
			<p>
				The source paths use a 24-unit view box. A document keeps its page icon in a short
				reference. A history event uses the action icon.
			</p>
			<Example part="Kind" label="Document sizes and work kinds">
				<div className={styles.glyphs}>
					{sizes.map((size) => (
						<span key={size}>
							<glyphs.Document size={size} />
							{size}
						</span>
					))}
				</div>
				<div className={styles.actions}>
					{["Document", "Collection", "Comment", "Revision", "Template"].map((label) => (
						<Kind key={label} kind={`docs.${label.toLowerCase()}`} label={label} />
					))}
				</div>
			</Example>
		</Guide>
	);
}
