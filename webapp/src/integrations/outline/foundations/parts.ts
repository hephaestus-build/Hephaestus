import { app, component, scene, sources } from "./sources";

export const parts = {
	Surface: {
		id: "OL-186",
		hint: "Set the page background, text color and spacing for an Outline example.",
		source: sources.theme,
	},
	Passage: {
		id: "OL-124",
		hint: "Show the source text under its recorded section heading.",
		source: sources.style,
	},
	Reference: {
		id: "OL-135",
		hint: "Link to an Outline document by its title in a sentence.",
		source: sources.metadata,
	},

	Workspace: {
		id: "OL-148",
		hint: "Review a page with the sidebar, editors, tasks and document statistics in view.",
		source: scene("Header"),
	},
	CompareVersions: {
		id: "OL-129",
		hint: "Read the exact insertions and deletions beside the selected revision.",
		source: scene("History/History"),
	},
	CommentedPage: {
		id: "OL-149",
		hint: "See the original sentence beside the replies that refer to it.",
		source: sources.comments,
	},
	DocumentLibrary: {
		id: "OL-150",
		hint: "Scan pinned pages and recent work together.",
		source: component("PinnedDocuments"),
	},
	DocumentExcerpt: {
		id: "OL-151",
		hint: "Highlight a verified quote inside its original paragraph.",
		source: sources.style,
	},
	Preview: {
		id: "OL-134",
		hint: "Check the document title, location and editor before you open it.",
		source: component("HoverPreview/HoverPreviewDocument"),
	},
	Evidence: {
		id: "OL-152",
		hint: "Read the recorded passage with its heading and the exact words that support the feedback.",
		source: sources.style,
	},
	DocumentPage: {
		id: "OL-132",
		hint: "Read the document title, path, notice, byline and body together.",
		source: scene("DocumentTitle"),
	},
	MobileComments: {
		id: "OL-133",
		hint: "Show the mobile drawer over the page that owns the thread.",
		source: scene("SidebarLayout"),
	},
	Brand: {
		id: "OL-01",
		hint: "Identify Outline as the source of the work beside the workspace name.",
		source: sources.brand,
	},
	Mark: {
		id: "OL-02",
		hint: "Identify Outline in a reference or beside the tool name.",
		source: component("Icons/OutlineIcon"),
	},
	Kind: {
		id: "OL-153",
		hint: "Identify a document, collection, revision, template or comment beside its name.",
		source: sources.kind,
	},
	DocumentStatus: {
		id: "OL-28",
		hint: "Show the document state that Outline reports beside the title.",
		source: sources.document,
	},
	Badge: {
		id: "OL-154",
		hint: "Label a draft in the sidebar or a person’s access level in sharing settings.",
		source: `${app}app/components/Badge.ts`,
	},
	Button: {
		id: "OL-155",
		hint: "Offer a document command in the toolbar or a local action in an example.",
		source: component("Button"),
	},
	Switch: {
		id: "OL-156",
		hint: "Show or change a preference in history or sharing settings.",
		source: component("Switch"),
	},
	KeyboardShortcut: {
		id: "OL-157",
		hint: "Show keys with spoken names for keyboard commands.",
		source: component("KeyboardShortcut"),
	},
	Text: {
		id: "OL-158",
		hint: "Set the hierarchy of body text and supporting details.",
		source: `${app}shared/components/Text.tsx`,
	},
	EditorHeading: {
		id: "OL-159",
		hint: "Identify a section in the document body.",
		source: sources.style,
	},
	Highlight: {
		id: "OL-98",
		hint: "Show text marked by the author or keep the current search term visible.",
		source: `${app}shared/utils/color.ts`,
	},
	TextColor: {
		id: "OL-160",
		hint: "Preserve an author’s text color in both themes.",
		source: `${app}shared/utils/color.ts`,
	},
	Code: {
		id: "OL-109",
		hint: "Keep a short literal or identifier separate from prose.",
		source: sources.style,
	},
	Rule: {
		id: "OL-111",
		hint: "Separate sections within a page.",
		source: sources.style,
	},
	Placeholder: {
		id: "OL-161",
		hint: "Show a field prompt or reserve a line while the document loads.",
		source: sources.template,
	},
	DocumentLink: {
		id: "OL-162",
		hint: "Use a known address for a document outside this page.",
		source: sources.routes,
	},
	Timestamp: {
		id: "OL-163",
		hint: "Use a short relative time for a reply or an absolute time for history.",
		source: `${app}shared/utils/date.ts`,
	},
	ReadingTime: {
		id: "OL-164",
		hint: "Show how long a page takes to read when the estimate is available.",
		source: component("ReadingTime"),
	},
	Counter: {
		id: "OL-165",
		hint: "Show the number of drafts or other items beside a navigation label.",
		source: component("Sidebar/components/DraftsLink"),
	},
	TaskCount: {
		id: "OL-105",
		hint: "Summarize checked tasks while keeping the total visible.",
		source: component("DocumentTasks"),
	},
	TeamLogo: {
		id: "OL-166",
		hint: "Identify a workspace in the sidebar.",
		source: component("Sidebar/App"),
	},
	PageIcon: {
		id: "OL-167",
		hint: "Distinguish an empty page, written page or custom emoji.",
		source: component("DocumentListItem"),
	},
	CollectionIcon: {
		id: "OL-06",
		hint: "Identify a named collection, private collection or custom emoji.",
		source: `${app}shared/utils/IconLibrary.tsx`,
	},
	Avatar: {
		id: "OL-168",
		hint: "Identify a person next to their name or contribution.",
		source: component("Avatar/Avatar"),
	},
	Presence: {
		id: "OL-169",
		hint: "Distinguish an active viewer from a person being followed.",
		source: component("Avatar/AvatarWithPresence"),
	},
	AvatarStack: {
		id: "OL-67",
		hint: "Show the people who edited a revision or are viewing a document.",
		source: component("Facepile"),
	},
	Mention: {
		id: "OL-69",
		hint: "Point to a person or group inside the text.",
		source: `${app}shared/editor/components/Mentions.tsx`,
	},
	DocumentMention: {
		id: "OL-78",
		hint: "Refer to a sibling page from a paragraph.",
		source: `${app}shared/editor/components/Mentions.tsx`,
	},
	LiveSelection: {
		id: "OL-170",
		hint: "Attribute a coauthor’s live selection.",
		source: scene("MultiplayerEditor"),
	},
	UnreadBadge: {
		id: "OL-171",
		hint: "Mark an unread notification.",
		source: component("UnreadBadge"),
	},
	SearchHighlight: {
		id: "OL-172",
		hint: "Keep a search term visible while reading a result.",
		source: scene("SearchHighlightChip"),
	},
	Progress: {
		id: "OL-173",
		hint: "Show how much work remains while documents load or import.",
		source: component("LoadingIndicator/LoadingIndicatorBar"),
	},
	PlaceholderText: {
		id: "OL-174",
		hint: "Reserve a line while a title or paragraph loads.",
		source: component("PlaceholderText"),
	},
	Row: {
		id: "OL-125",
		hint: "Show the document, collection, editor and publication state together in a work list.",
		source: component("DocumentListItem"),
	},
	DocumentCard: {
		id: "OL-175",
		hint: "Show a pinned document or preview its contents before opening it.",
		source: component("DocumentCard"),
	},
	PinnedDocuments: {
		id: "OL-126",
		hint: "Lay out a set of pins above recent documents.",
		source: component("PinnedDocuments"),
	},
	DocumentPreview: {
		id: "OL-127",
		hint: "Identify a page and its location before opening it.",
		source: component("HoverPreview/HoverPreviewDocument"),
	},
	DocumentNotice: {
		id: "OL-25",
		hint: "Explain who archived or deleted the page and when it expires.",
		source: sources.notices,
	},
	DocumentMeta: {
		id: "OL-66",
		hint: "Show the latest change, comments and readership.",
		source: scene("DocumentMeta"),
	},
	Byline: {
		id: "OL-176",
		hint: "Attribute a document change to its actor and collection.",
		source: sources.metadata,
	},
	DocumentStats: {
		id: "OL-177",
		hint: "Count words, characters and paragraphs in a document or selection.",
		source: scene("DocumentStats"),
	},
	Insights: {
		id: "OL-178",
		hint: "Inspect document provenance and the roles of the people who changed it.",
		source: scene("Insights"),
	},
	WorkspaceSidebar: {
		id: "OL-07",
		hint: "Navigate from a workspace to starred pages, collections, Archive and Trash.",
		source: component("Sidebar/App"),
	},
	CollectionHeading: {
		id: "OL-08",
		hint: "Show a collection’s description and size.",
		source: sources.book,
	},
	CollectionTree: {
		id: "OL-74",
		hint: "Locate a document among nested and collapsed siblings.",
		source: component("Sidebar/components/DocumentTree"),
	},
	Breadcrumb: {
		id: "OL-75",
		hint: "Show the collection and ancestors of the current page.",
		source: component("DocumentBreadcrumb"),
	},
	Contents: {
		id: "OL-76",
		hint: "Show heading depth and the current section.",
		source: scene("Contents"),
	},
	Backlinks: {
		id: "OL-77",
		hint: "List pages that refer to this document.",
		source: scene("References"),
	},
	FindDocument: {
		id: "OL-79",
		hint: "Distinguish search results with the same title by their paths.",
		source: component("CommandBar/CommandBar"),
	},
	ListState: {
		id: "OL-179",
		hint: "Explain why the document list has no results or cannot load.",
		source: component("List/Error"),
	},
	Thread: {
		id: "OL-14",
		hint: "Keep a comment, its quoted text, replies and resolution together.",
		source: scene("Comments/CommentThread"),
	},
	Comment: {
		id: "OL-32",
		hint: "Read an open discussion, reply in context or start a comment on a passage.",
		source: scene("Comments/Comments"),
	},
	CommentDrawer: {
		id: "OL-180",
		hint: "Read replies in a bottom drawer on a phone.",
		source: scene("SidebarLayout"),
	},
	CommentDraft: {
		id: "OL-91",
		hint: "Distinguish a page comment, a selection comment and a reply.",
		source: scene("Comments/CommentForm"),
	},
	ThreadMenu: {
		id: "OL-94",
		hint: "Show the commands that apply before and after resolution.",
		source: scene("Comments/CommentThreadItem"),
	},
	Reaction: {
		id: "OL-15",
		hint: "Show who reacted to a comment and how many people chose the same emoji.",
		source: sources.comments,
	},
	Notification: {
		id: "OL-58",
		hint: "Tell a reader which document or conversation changed.",
		source: sources.notification,
	},
	Contributors: {
		id: "OL-64",
		hint: "Distinguish a creator, previous editors and current viewers.",
		source: scene("Insights"),
	},
	Sharing: {
		id: "OL-38",
		hint: "Distinguish the internal link from a published link and inherited access.",
		source: component("Sharing/Document/SharePopover"),
	},
	PublicAccess: {
		id: "OL-181",
		hint: "Explain the public URL and which parent controls access.",
		source: component("Sharing/Document/PublicAccess"),
	},
	ShareSettings: {
		id: "OL-182",
		hint: "Inspect display settings, indexing, subscriptions and expiry.",
		source: component("Sharing/components/ShareSettingsPopover"),
	},
	RevisionHistory: {
		id: "OL-128",
		hint: "Follow edits and access changes in time order.",
		source: scene("History/History"),
	},
	HistoryLine: {
		id: "OL-12",
		hint: "Identify the contributors to one revision or the actor behind one event.",
		source: sources.revisions,
	},
	RevisionDiff: {
		id: "OL-95",
		hint: "Distinguish text that changed from text that stayed the same.",
		source: `${app}shared/editor/extensions/Diff.ts`,
	},
	RecordedEvent: {
		id: "OL-45",
		hint: "Show a recorded event when the actor is unavailable.",
		source: sources.events,
	},
	ChangePosition: {
		id: "OL-96",
		hint: "Locate the current change in a comparison.",
		source: scene("ChangesNavigation"),
	},
	RevisionCommands: {
		id: "OL-97",
		hint: "Show commands for an earlier revision in the correct edition.",
		source: `${app}app/menus/RevisionMenu.tsx`,
	},
	DocumentCommands: {
		id: "OL-117",
		hint: "Show star and notification settings independently.",
		source: sources.actions,
	},
	PageTools: {
		id: "OL-121",
		hint: "Show the document controls for a draft, reader or editor.",
		source: scene("Header"),
	},
	CommandMenu: {
		id: "OL-112",
		hint: "Show insertion choices and their keyboard shortcuts.",
		source: sources.insert,
	},
	Formatting: {
		id: "OL-114",
		hint: "Show selection formatting in a regular page or a template.",
		source: `${app}app/editor/menus/formatting.tsx`,
	},
	Template: {
		id: "OL-11",
		hint: "See the scope and fields that a template will supply.",
		source: sources.template,
	},
	TemplatePicker: {
		id: "OL-116",
		hint: "Identify which template will start the document.",
		source: `${app}app/menus/TemplatesMenu.tsx`,
	},
	Alert: {
		id: "OL-99",
		hint: "Set a tip, warning or other instruction apart from the document text.",
		source: sources.insert,
	},
	NoticeMenu: {
		id: "OL-113",
		hint: "Choose a notice style when inserting a block.",
		source: `${app}app/editor/menus/notice.tsx`,
	},
	TodoList: {
		id: "OL-104",
		hint: "Read completed and open tasks in document order.",
		source: sources.insert,
	},
	ToggleBlock: {
		id: "OL-108",
		hint: "Keep supporting details under a short heading.",
		source: sources.toggle,
	},
	FileAttachment: {
		id: "OL-16",
		hint: "Identify an attachment and its size without downloading it.",
		source: sources.insert,
	},
	DataTable: {
		id: "OL-106",
		hint: "Compare rows of structured document content.",
		source: sources.insert,
	},
	TableTools: {
		id: "OL-183",
		hint: "Inspect commands for a row, column or range of cells.",
		source: `${app}shared/editor/nodes/Table.ts`,
	},
	CodeBlock: {
		id: "OL-184",
		hint: "Read a code sample as plain text with its language.",
		source: `${app}shared/editor/nodes/CodeBlock.ts`,
	},
	ColorPalette: {
		id: "OL-185",
		hint: "Compare editor text, highlight and cell colors in both themes.",
		source: `${app}shared/utils/color.ts`,
	},
	Toast: {
		id: "OL-61",
		hint: "Confirm a completed action without interrupting the editor.",
		source: component("Toasts"),
	},
	Offline: {
		id: "OL-123",
		hint: "Explain what happens to edits when a connection drops.",
		source: scene("ConnectionStatus"),
	},
} as const;
export type PartName = keyof typeof parts;
