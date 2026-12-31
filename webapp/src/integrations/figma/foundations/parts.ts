import { source } from "./sources";

export const parts = {
	Reference: {
		hint: "Name the FigJam board in a sentence and link to the original.",
		source: source.jam,
	},
	Row: { hint: "Show the board and its capture time in a list of work.", source: source.jam },
	BoardTools: { hint: "Identify which tool a facilitator selected.", source: source.jam },
	CommentPin: {
		hint: "Locate a comment and indicate if it has been read.",
		source: source.comment,
	},
	Connector: {
		hint: "Preserve the label and direction of a connection.",
		source: source.connector,
	},
	Cursor: { hint: "Show a collaborator’s location or a cursor chat message.", source: source.chat },
	DevStatus: {
		hint: "Keep the Changed signal separate from handoff status.",
		source: source.ready,
	},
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
	Shape: { hint: "Name a step, start, end or decision in a flowchart.", source: source.shape },
	LayerRow: { hint: "Identify an instance, parent layer or hidden object.", source: source.layer },
	Stamp: { hint: "Show a lasting reaction on a board.", source: source.stamp },
	Tally: { hint: "Show the public count on one object after voting ends.", source: source.vote },
	Timestamp: { hint: "Preserve the time of a capture or review.", source: source.request },
	VoteStamp: {
		hint: "Distinguish a vote from a regular stamp by its sparkle.",
		source: source.vote,
	},
	VoteWheel: { hint: "Keep the participant’s remaining votes in view.", source: source.vote },
	ZoomControls: {
		hint: "Show the floating zoom and help controls in a board image.",
		source: source.jam,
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
	FigJamBoard: {
		hint: "Follow a connection through an excerpt when its ends are known.",
		source: source.jam,
	},
	FigmaActivity: {
		hint: "Attribute a handoff, review or library event to its actor.",
		source: source.version,
	},
	JamCanvas: { hint: "Separate the board plane from the surrounding preview.", source: source.jam },
	JamSection: {
		hint: "Keep related notes together under the section name.",
		source: source.workshop,
	},
	NativeEvidence: {
		hint: "Supply board facts to the shared evidence frame.",
		source: source.workshop,
	},
	NativePreview: {
		hint: "Read a linked board or frame without leaving the current view.",
		source: source.editor,
	},
	StickyNote: {
		hint: "Read a note with its author, formatting and persistent stamps.",
		source: source.sticky,
	},
	VersionHistory: {
		hint: "Distinguish named versions from autosaves and handoffs.",
		source: source.version,
	},
	VotingSession: { hint: "Keep private votes apart from the final results.", source: source.vote },
};
