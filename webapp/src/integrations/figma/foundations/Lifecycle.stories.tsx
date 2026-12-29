import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Mark } from "@/integrations/figma/components/Mark";
import { Stamp } from "@/integrations/figma/components/Stamp";
import {
	BranchReview,
	DevStatus,
	FigmaPath,
	State,
	FileCard,
	LayerRow,
} from "@/integrations/figma/examples/Design";
import {
	ComponentSet,
	DesignCanvas,
	DesignFrame,
	LayerPanel,
	Properties,
	Selection,
} from "@/integrations/figma/examples/DesignCanvas";
import { FileBrowser } from "@/integrations/figma/examples/FileBrowser";
import { BranchComparison, Editor } from "@/integrations/figma/examples/trail";
import { Journey, VoteBoard, Workshop } from "@/integrations/figma/examples/workshop";
import { adapter } from "@/integrations/figma/integration";
import {
	CommentPin,
	CommentThread,
	Cursor,
	Avatar,
	FigmaActivity,
	VersionHistory,
} from "@/integrations/figma/items/board/Collaboration";
import {
	Connector,
	FigJamBoard,
	JamCanvas,
	JamSection,
	Shape,
	StickyNote,
	VotingSession,
} from "@/integrations/figma/items/board/FigJam";
import {
	BoardEntry,
	BoardExcerpt,
	CapturedElement,
	CapturedSection,
	NativeEvidence,
	NativePreview,
} from "@/integrations/figma/items/board/Preview";
import { checkBoard } from "@/stories/integrations/contrast";
import { ProviderBoard } from "@/stories/integrations/ProviderBoard";
import { board } from "./board";
import { boardExample, discussion, selection, snapshot } from "./fixtures";
import { Phone, Unknown } from "./gallery";
import { Lifecycle } from "./Lifecycle";

// This gallery compares several independent surfaces in the same two registers.
const meta = preview.meta({
	component: Lifecycle,
	parameters: {
		layout: "fullscreen",
		docs: {
			description: {
				component:
					"Follow the people, states and events behind a FigJam vote, a design review and a developer handoff.",
			},
		},
	},
	subcomponents: {
		Mark,
		State,
		FigmaPath,
		FileCard,
		LayerRow,
		LayerPanel,
		BranchReview,
		DevStatus,
		DesignCanvas,
		DesignFrame,
		Selection,
		ComponentSet,
		Properties,
		Avatar,
		Cursor,
		CommentThread,
		CommentPin,
		FigmaActivity,
		VersionHistory,
		FigJamBoard,
		JamCanvas,
		JamSection,
		Shape,
		Connector,
		Stamp,
		StickyNote,
		VotingSession,
		BoardEntry,
		BoardExcerpt,
		CapturedElement,
		CapturedSection,
		NativePreview,
		NativeEvidence,
	},
});

export const Board = meta.story({
	render: () => <ProviderBoard board={board} />,
	play: checkBoard,
});

export const WorkAndState = meta.story({
	parameters: { layout: "padded" },
	render: () => <Lifecycle />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2, name: "Work and state" })).toBeVisible();
	},
});
export const WorkAndStateNarrow = meta.story({
	parameters: { layout: "padded" },
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <Lifecycle />,
});
export const WorkshopOnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => (
		<div className="grid gap-4 p-3">
			<Workshop />
			<Journey />
		</div>
	),
});

export const DarkEditor = meta.story({
	globals: { theme: "dark" },
	render: () => (
		<div className="grid gap-4 p-3">
			<Editor />
			<CommentThread thread={discussion} />
		</div>
	),
});

export const SmallPhone = meta.story({
	globals: { theme: "dark" },
	render: () => (
		<div dir="rtl" data-width="210" className="grid w-[210px] max-w-full grid-cols-1 gap-4">
			<Phone />
			<Editor />
			<BranchComparison />
			<FileBrowser />
			<Workshop />
			<VoteBoard phase="results" />
			<VoteBoard phase="voting" />
			<NativeEvidence {...boardExample} />
		</div>
	),
	play: async ({ canvasElement }) => {
		await document.fonts.ready;
		const frame = canvasElement.querySelector('[data-width="210"]');
		if (!frame) {
			throw new Error("Missing phone example");
		}
		await expect(frame.scrollWidth).toBeLessThanOrEqual(frame.clientWidth + 1);
	},
});
export const Voting = meta.story({
	parameters: { layout: "padded" },
	render: () => <VoteBoard phase="voting" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("2 of 3 votes used")).toBeVisible();
		await expect(canvas.queryByText("Results")).toBeNull();
		await expect(canvas.getAllByRole("listitem")).toHaveLength(3);
		await expect(canvas.queryByText("7 votes")).toBeNull();
		await expect(canvas.getByText("1 vote left")).toBeVisible();
		await expect(canvas.queryByText("I’ll test this one")).toBeNull();
	},
});

export const Results = meta.story({
	parameters: { layout: "padded" },
	render: () => <VoteBoard phase="results" />,
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(3);
		await expect(canvas.getByText("7 votes")).toBeVisible();
		await expect(canvas.getByText("I’ll test this one")).toBeVisible();
	},
});

export const ChangedAfterCompletion = meta.story({
	parameters: { layout: "centered" },
	render: () => <DevStatus handoff={{ status: "COMPLETED", changed: true }} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Completed · Changed")).toBeVisible();
	},
});

export const BoardEntries = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => (
		<div className="grid justify-items-start gap-3 p-3">
			{selection.map((element) => (
				<BoardEntry
					key={element.id}
					kind={element.kind.replace("figma.", "")}
					text={element.text.join("\n")}
				/>
			))}
		</div>
	),
});
export const CapturedSelection = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => (
		<div className="grid gap-4 p-3">
			{selection.map((element) => (
				<CapturedElement key={element.id} element={element} />
			))}
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Row 2, column 2: Check storage")).toBeVisible();
		await expect(canvas.getByText(/Connector “Try” from/u)).toBeVisible();
		await expect(canvas.queryByText("Lea")).toBeNull();
	},
});

export const DirectChildren = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <CapturedSection elements={selection} sectionId="8:1" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Section: Trail interviews")).toBeVisible();
		await expect(canvas.getByText("Sticky note: No signal after the first bend")).toBeVisible();
		await expect(canvas.getByText("Table, 2 rows × 2 columns")).toBeVisible();
		await expect(canvas.queryByText("Row 2, column 2: Check storage")).toBeNull();
	},
});

const words = "Keep <strong>this</strong> on the board.";
export const ConnectedEvidence = meta.story({
	globals: { viewport: { value: "reflow" } },
	parameters: { layout: "padded" },
	render: () => <NativeEvidence {...boardExample} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Before leaving home")).toBeVisible();
		await expect(canvas.getByText("Lea")).toBeVisible();
		await expect(canvas.getByText("Sol")).toBeVisible();
		await expect(canvas.getByText("Try")).toBeVisible();
		await expect(canvas.getByRole("img", { name: "curved connector" })).toBeVisible();
		await expect(canvas.getByRole("img", { name: "+1" })).toBeVisible();
		await expect(canvas.queryByText("Results")).toBeNull();
	},
});

export const EvidenceAsText = meta.story({
	parameters: { layout: "padded" },
	render: () => (
		<NativeEvidence to={snapshot.to} facts={{ evidence: { kind: "board", text: words } }} />
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText(words)).toBeVisible();
	},
});

export const Removed = meta.story({
	parameters: { layout: "padded" },
	render: () => (
		<div>
			<span>Removed</span>
			<NativeEvidence to={{ ...snapshot.to, availability: "REMOVED" }} facts={snapshot.facts} />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Removed")).toBeVisible();
		await expect(canvas.queryByText(snapshot.facts.evidence.text)).toBeNull();
	},
});

export const UnavailablePlace = meta.story({
	parameters: { layout: "padded" },
	render: () => (
		<NativePreview
			to={{
				...snapshot.to,
				title: undefined,
				path: "Private folder",
				place: { availability: "UNAVAILABLE" },
			}}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText(snapshot.to.noun.one)).toBeVisible();
		await expect(canvas.queryByText("Private folder")).toBeNull();
	},
});

export const UnknownStatus = meta.story({
	parameters: { layout: "padded" },
	render: () => <Unknown register="native" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Status unknown")).toBeVisible();
		await expect(canvas.queryByText("Ready for dev")).toBeNull();
	},
});

export const KindIcons = meta.story({
	parameters: { layout: "padded" },
	render: () => (
		<div className="flex flex-wrap gap-3">
			{[
				"design.board",
				"design.file",
				"design.frame",
				"design.section",
				"design.component",
				"design.sticky",
				"design.comment",
				"sticky",
				"connector",
				"table",
				"cell",
				"section",
				"shape",
				"text",
			].map((kind) => {
				const Icon = adapter.kind(kind);
				return (
					Icon && (
						<span key={kind}>
							<Icon size={20} aria-hidden />
							{kind}
						</span>
					)
				);
			})}
		</div>
	),
	play: async ({ canvas }) => {
		for (const [kind, name] of [
			["design.board", "jam"],
			["design.file", "design"],
			["design.frame", "frame"],
			["design.section", "section"],
			["sticky", "sticky"],
			["connector", "connector"],
			["table", "table"],
			["cell", "cell"],
			["section", "section"],
			["shape", "shape"],
			["text", "text"],
		] as const) {
			await expect(canvas.getByText(kind).querySelector("svg")).toHaveAttribute("data-icon", name);
		}
		await expect(adapter.kind("design.unknown")).toBeUndefined();
		await expect(adapter.state("design.board", "READY_FOR_DEV")).toBeUndefined();
	},
});
