import { source } from "./sources";

export const parts = {
	Reference: {
		hint: "Name the FigJam board in a sentence and link to the original.",
		source: source.jam,
	},
	Row: { hint: "Show the board and its capture time in a list of work.", source: source.jam },
	AlignmentGrid: {
		hint: "Locate the selected child alignment in auto layout.",
		source: source.flows,
	},
	BoardTools: { hint: "Identify which tool a facilitator selected.", source: source.jam },
	Choice: { hint: "Record the version chosen for one conflict.", source: source.update },
	ColorChip: {
		hint: "Pair the actual fill with its hex value and opacity.",
		source: source.inspect,
	},
	CommentPin: {
		hint: "Locate a comment and indicate if it has been read.",
		source: source.comment,
	},
	Connector: {
		hint: "Preserve the label and direction of a connection.",
		source: source.connector,
	},
	Counter: { hint: "Pair a count with its filter or collection.", source: source.ready },
	Cursor: { hint: "Show a collaborator’s location or a cursor chat message.", source: source.chat },
	DevStatus: {
		hint: "Keep the Changed signal separate from handoff status.",
		source: source.ready,
	},
	Direction: { hint: "Compare flow choices with the active one.", source: source.flows },
	Avatar: { hint: "Pair the participant’s initial with their name.", source: source.share },
	Mark: {
		hint: "Identify Figma when the surrounding list mixes tools.",
		source: source.brand,
	},
	FigmaPath: {
		hint: "Disambiguate frames that share a name on different pages.",
		source: source.share,
	},
	State: {
		hint: "Describe the current state without relying on color.",
		source: source.folders,
	},
	Fork: { hint: "Join a decision to its two outcomes.", source: source.connector },
	Shape: { hint: "Name a step, start, end or decision in a flowchart.", source: source.shape },
	LayerRow: { hint: "Identify an instance, parent layer or hidden object.", source: source.layer },
	NoteTools: { hint: "Read the text formatting of the selected sticky.", source: source.sticky },
	Selection: {
		hint: "Show the bounds and dimensions of a selected design node.",
		source: source.annotation,
	},
	SelectionBounds: {
		hint: "Identify the note and its four connection ports.",
		source: source.sticky,
	},
	Stamp: { hint: "Show a lasting reaction on a board.", source: source.stamp },
	StickyPalette: {
		hint: "Show the current paper color in the note toolbar.",
		source: source.colors,
	},
	Tally: { hint: "Show the public count on one object after voting ends.", source: source.vote },
	Timestamp: { hint: "Preserve the time of a capture or review.", source: source.request },
	ValueField: { hint: "Show a measured value, menu or bound property.", source: source.ui3 },
	VariableValue: {
		hint: "Show a literal or a link to another variable.",
		source: source.collections,
	},
	VoteStamp: {
		hint: "Distinguish a vote from a regular stamp by its sparkle.",
		source: source.vote,
	},
	VoteWheel: { hint: "Keep the participant’s remaining votes in view.", source: source.vote },
	ZoomControls: {
		hint: "Show the floating zoom and help controls in a board image.",
		source: source.jam,
	},
	AutoLayout: {
		hint: "Read sizing, flow, alignment, gaps and padding together.",
		source: source.ui3,
	},
	BoardEntry: {
		hint: "Read a board element with its original words intact.",
		source: source.workshop,
	},
	BoardExcerpt: {
		hint: "Keep unknown connections in words when a capture lacks endpoints.",
		source: source.workshop,
	},
	BranchReview: {
		hint: "Identify the main file and review state of a branch.",
		source: source.branch,
	},
	CaptureNote: {
		hint: "Tell the reader what the selection excludes and when it was captured.",
		source: source.workshop,
	},
	CapturedElement: {
		hint: "Render the text from one element of a saved selection.",
		source: source.workshop,
	},
	CapturedSection: {
		hint: "Group the direct children by the captured parent identifier.",
		source: source.workshop,
	},
	CommentThread: {
		hint: "Trace a mention, reaction, reply and resolution.",
		source: source.comment,
	},
	ComponentSet: {
		hint: "Compare the default and saved variants together.",
		source: source.variants,
	},
	ConflictList: { hint: "Track each layer that still needs a decision.", source: source.update },
	DecisionFlow: {
		hint: "Connect both outcomes to their decision across screen sizes.",
		source: source.connector,
	},
	DesignCanvas: {
		hint: "Place layers and artwork on the same design canvas.",
		source: source.editor,
	},
	DesignFrame: {
		hint: "Preserve a frame name and its Dev Mode status above the artwork.",
		source: source.frame,
	},
	FigJamBoard: {
		hint: "Follow a connection through an excerpt when its ends are known.",
		source: source.jam,
	},
	FigmaActivity: {
		hint: "Attribute a handoff, review or library event to its actor.",
		source: source.version,
	},
	FileCard: {
		hint: "Identify the main file, open branches and the last edit.",
		source: source.files,
	},
	FolderRow: {
		hint: "Explain whether a folder inherits access from its parent.",
		source: source.folders,
	},
	JamCanvas: { hint: "Separate the board plane from the surrounding preview.", source: source.jam },
	JamSection: {
		hint: "Keep related notes together under the section name.",
		source: source.workshop,
	},
	LayerPanel: {
		hint: "Show the selected page and the layer tree underneath it.",
		source: source.layer,
	},
	NativeEvidence: {
		hint: "Supply board facts to the shared evidence frame.",
		source: source.workshop,
	},
	NativePreview: {
		hint: "Read a linked board or frame without leaving the current view.",
		source: source.editor,
	},
	Properties: { hint: "Identify the exact property changed in a review.", source: source.inspect },
	ReadyForDev: {
		hint: "Compare recent updates and counts across handoff states.",
		source: source.ready,
	},
	ReviewRequest: {
		hint: "Pair a review request with the reviewer’s response.",
		source: source.request,
	},
	StickyNote: {
		hint: "Read a note with its author, formatting and persistent stamps.",
		source: source.sticky,
	},
	VariableCollection: {
		hint: "Compare two modes and follow aliases within a collection.",
		source: source.modes,
	},
	VersionHistory: {
		hint: "Distinguish named versions from autosaves and handoffs.",
		source: source.version,
	},
	VotingSession: { hint: "Keep private votes apart from the final results.", source: source.vote },
	Bezier: { hint: "Show the handles of a selected vector path.", source: source.vector },
	BranchComparison: {
		hint: "Compare competing layer values before a merge.",
		source: source.update,
	},
	Editor: {
		hint: "Inspect the selected instance with its page, layers and canvas.",
		source: source.editor,
	},
	Excerpt: {
		hint: "Show a framed excerpt with its capture time and specific omissions.",
		source: source.workshop,
	},
	FileBrowser: {
		hint: "Locate the main file and the research board inside a nested folder.",
		source: source.folders,
	},
	FrameDetail: {
		hint: "Inspect a named frame and the measured instance within it.",
		source: source.annotation,
	},
	HandoffFeed: {
		hint: "Compare designs ready for implementation with completed work.",
		source: source.ready,
	},
	InspectInstance: {
		hint: "Read a selected instance alongside its auto layout and fill.",
		source: source.inspect,
	},
	JamTile: { hint: "Match a board thumbnail to its file name.", source: source.jam },
	Journey: {
		hint: "Trace the offline download decision on a phone or desktop.",
		source: source.connector,
	},
	MixedList: {
		hint: "Recognize files, comments, branches and handoffs in one list.",
		source: source.files,
	},
	Notification: {
		hint: "Identify the file and the person who mentioned you.",
		source: source.mobile,
	},
	Participants: {
		hint: "Read the participant stack without losing the overflow count.",
		source: source.jam,
	},
	Phone: {
		hint: "Check file details and a pinned comment on a narrow screen.",
		source: source.mobile,
	},
	ProjectHistory: {
		hint: "Trace each decision from branch creation through handoff.",
		source: source.version,
	},
	Prototype: {
		hint: "Follow the prototype from the offline action to the saved screen.",
		source: source.prototype,
	},
	Sharing: { hint: "Compare owner, edit and view access for a single file.", source: source.share },
	Sketch: {
		hint: "Keep hand-drawn annotations separate from captured text.",
		source: source.drawing,
	},
	StampWheel: {
		hint: "Compare lasting stamps with the temporary emotes at the center.",
		source: source.stamp,
	},
	StickySelection: {
		hint: "Check sticky scaling against the fixed toolbar and handles.",
		source: source.sticky,
	},
	TableNotes: {
		hint: "Read an interview note in its row and column context.",
		source: source.table,
	},
	TrailTile: {
		hint: "Recognize the main design file by its cover and branch count.",
		source: source.files,
	},
	Unknown: {
		hint: "Keep unrecognized state labels without inferring a lifecycle.",
		source: source.webhook,
	},
	Variants: {
		hint: "Compare how a map action changes after the download.",
		source: source.variants,
	},
	Versions: {
		hint: "Follow a named change, handoff and completion in reverse order.",
		source: source.version,
	},
	VoteBoard: {
		hint: "Compare private votes with the public results on the same board.",
		source: source.vote,
	},
	Wordmark: {
		hint: "Use the official wordmark on the appropriate background.",
		source: source.brand,
	},
	Workshop: {
		hint: "Show a team sorting field notes and responding in real time.",
		source: source.jam,
	},
};
