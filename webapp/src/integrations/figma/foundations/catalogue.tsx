import type { ReactElement } from "react";
import type { PieceId } from "@/domain/integrations/contract/define-integration";
import { DesignFrame, Properties, Selection } from "@/integrations/figma/examples/DesignCanvas";
import { CopperPass, SaveMap } from "@/integrations/figma/examples/trail";
import { CaptureNote } from "@/integrations/figma/items/board/CaptureNote";
import { JamCanvas, StickyNote, FigJamBoard } from "@/integrations/figma/items/board/FigJam";
import { NativeEvidence } from "@/integrations/figma/items/board/Preview";
import type { ProviderCatalogGroup } from "@/stories/integrations/ProviderCatalog";
import { board } from "./board";
import { boardExample, notes, capturedAt } from "./fixtures";
import { parts } from "./parts";
import s from "./tokens.module.css";

const examples = new Map(board.pieces.map((item) => [item.id, item]));
function preview(example: PieceId | ReactElement) {
	if (typeof example !== "string") {
		return { sample: example };
	}
	const piece = examples.get(example);
	if (!piece) {
		throw new Error(`Missing Figma example ${example}`);
	}
	return { sample: piece.render("native"), wide: piece.wide };
}
const pages = new Map<string, string>([
	["NativePreview", "Preview"],
	["FigmaPath", "Breadcrumb"],
	["JamCanvas", "Canvas"],
	["CommentThread", "Thread"],
	["NativeEvidence", "Citation"],
	["Wordmark", "Brand"],
	["Phone", "Mobile"],
	["FigJamBoard", "Board"],
	["JamSection", "CanvasSection"],
	["FigmaActivity", "Activity"],
]);
function part(
	group: "primitives" | "components" | "compositions",
	name: keyof typeof parts,
	example: PieceId | ReactElement,
) {
	return {
		id: name,
		name,
		section: group,
		page: pages.get(name) ?? name,
		hint: parts[name].hint,
		...preview(example),
	};
}
export const groups = [
	{
		name: "Compositions",
		hint: "Follow the work from a FigJam workshop to a finished design.",
		parts: [
			part("compositions", "Workshop", "FG-123"),
			part("compositions", "StickySelection", "FG-155"),
			part("compositions", "VoteBoard", "FG-122"),
			part("compositions", "Journey", "FG-124"),
			part("compositions", "Editor", "FG-125"),
			part("compositions", "HandoffFeed", "FG-126"),
			part("compositions", "FileBrowser", "FG-156"),
			part("compositions", "InspectInstance", "FG-157"),
			part("compositions", "BranchComparison", "FG-121"),
			part("compositions", "ProjectHistory", "FG-127"),
			part("compositions", "Unknown", "FG-103"),
			part("compositions", "Excerpt", "FG-129"),
			part("compositions", "MixedList", "FG-130"),
			part("compositions", "Phone", "FG-131"),
			part("compositions", "Prototype", "FG-45"),
			part("compositions", "TableNotes", "FG-43"),
			part("compositions", "StampWheel", "FG-39"),
			part("compositions", "Sketch", "FG-42"),
			part("compositions", "Sharing", "FG-82"),
			part("compositions", "Notification", "FG-81"),
			part("compositions", "FrameDetail", "FG-120"),
			part("compositions", "Variants", "FG-116"),
			part("compositions", "Versions", "FG-22"),
			part("compositions", "Participants", "FG-86"),
			part("compositions", "JamTile", "FG-09"),
			part("compositions", "TrailTile", "FG-08"),
			part("compositions", "Wordmark", "FG-02"),
			part("compositions", "Bezier", "FG-44"),
		],
	},
	{
		name: "Primitives",
		hint: "Use a single mark, control or signal in a dense view.",
		parts: [
			part("primitives", "Mark", "FG-01"),
			part("primitives", "Stamp", "FG-158"),
			part("primitives", "VoteStamp", "FG-139"),
			part("primitives", "VoteWheel", "FG-140"),
			part("primitives", "Tally", "FG-141"),
			part("primitives", "StickyPalette", "FG-07"),
			part("primitives", "NoteTools", "FG-135"),
			part("primitives", "SelectionBounds", "FG-136"),
			part("primitives", "BoardTools", "FG-137"),
			part("primitives", "ZoomControls", "FG-138"),
			part("primitives", "Connector", "FG-36"),
			part("primitives", "Fork", "FG-142"),
			part("primitives", "Shape", "FG-35"),
			part("primitives", "AlignmentGrid", "FG-143"),
			part("primitives", "Direction", "FG-144"),
			part("primitives", "ValueField", "FG-145"),
			part("primitives", "ColorChip", "FG-118"),
			part("primitives", "VariableValue", "FG-146"),
			part("primitives", "Avatar", "FG-159"),
			part("primitives", "Cursor", "FG-88"),
			part("primitives", "CommentPin", "FG-113"),
			part("primitives", "Timestamp", "FG-151"),
			part("primitives", "Counter", "FG-152"),
			part("primitives", "Choice", "FG-153"),
			part("primitives", "State", "FG-48"),
			part("primitives", "DevStatus", "FG-59"),
			part("primitives", "LayerRow", "FG-15"),
			part("primitives", "FigmaPath", "FG-95"),
			part(
				"primitives",
				"Selection",
				<div className={s.measure}>
					<Selection kind="instance" width={216} height={40}>
						<SaveMap />
					</Selection>
				</div>,
			),
		],
	},
	{
		name: "Components",
		hint: "Keep names, context and evidence together.",
		parts: [
			part("components", "StickyNote", "FG-25"),
			part("components", "JamSection", "FG-24"),
			part(
				"components",
				"JamCanvas",
				<JamCanvas>
					<StickyNote note={notes[2]} />
				</JamCanvas>,
			),
			{
				...part(
					"components",
					"FigJamBoard",
					<FigJamBoard board={boardExample.facts.evidence.board} />,
				),
				wide: true,
			},
			part("components", "DecisionFlow", "FG-124"),
			part("components", "VotingSession", "FG-67"),
			part("components", "FileCard", "FG-08"),
			part("components", "FolderRow", "FG-149"),
			part("components", "BranchReview", "FG-10"),
			part("components", "ReviewRequest", "FG-52"),
			part("components", "ConflictList", "FG-154"),
			part("components", "LayerPanel", "FG-115"),
			part("components", "AutoLayout", "FG-117"),
			part("components", "VariableCollection", "FG-148"),
			part("components", "ComponentSet", "FG-116"),
			part(
				"components",
				"Properties",
				<Properties
					title="Text"
					items={[{ name: "Label", previous: "Save map", value: "Save map · 8 MB" }]}
				/>,
			),
			part(
				"components",
				"DesignFrame",
				<DesignFrame frame={{ name: "Copper Pass", handoff: { status: "READY_FOR_DEV" } }}>
					<CopperPass />
				</DesignFrame>,
			),
			part("components", "DesignCanvas", "FG-125"),
			part("components", "CommentThread", "FG-23"),
			part("components", "FigmaActivity", "FG-76"),
			part("components", "VersionHistory", "FG-22"),
			part("components", "ReadyForDev", "FG-126"),
			part("components", "BoardEntry", "FG-105"),
			part("components", "CapturedElement", "FG-107"),
			part("components", "CapturedSection", "FG-132"),
			part("components", "BoardExcerpt", "FG-111"),
			part("components", "NativePreview", "FG-134"),
			{ ...part("components", "NativeEvidence", <NativeEvidence {...boardExample} />), wide: true },
			part(
				"components",
				"CaptureNote",
				<CaptureNote at={capturedAt} omissions="The selection omits stamps and other sections." />,
			),
		],
	},
] satisfies readonly ProviderCatalogGroup[];
