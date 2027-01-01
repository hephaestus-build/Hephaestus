import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ItemReference } from "@/integrations/items/ItemReference";
import { Surface } from "@/integrations/outline/components/Surface";
import { OutlineCollectionIcon } from "@/integrations/outline/items/document/CollectionIcon";
import { Comments } from "@/integrations/outline/items/document/CommentThread";
import {
	DocumentExcerpt,
	NativeEvidence,
	NativePreview,
} from "@/integrations/outline/items/document/Preview";
import { RevisionHistory } from "@/integrations/outline/items/document/RevisionHistory";
import { checkBoard } from "@/stories/integrations/contrast";
import { ProviderBoard } from "@/stories/integrations/ProviderBoard";
import { expectNoPageOverflow } from "@/stories/reflow";
import { board } from "./board";
import { evidence, finalThread, longTitle, question, reference, revisions } from "./fixtures";
import { WorkAndState } from "./WorkAndState";

const meta = preview.meta({ parameters: { layout: "fullscreen" } });
export const Board = meta.story({
	render: () => <ProviderBoard board={board} />,
	play: checkBoard,
});

export const WorkAndStateExamples = meta.story({ render: () => <WorkAndState /> });
const published = { ...reference, state: { code: "PUBLISHED", name: "Published" } };
const quoted = { ...evidence, evidence: { ...evidence.evidence, quote: "21:40" } };
export const DocumentReferences = meta.story({
	render: () => (
		<div className="grid max-w-2xl min-w-0 gap-5 p-4">
			<p>
				Check <ItemReference to={published} level="short" interactive={false} /> before you leave.
			</p>
			<ItemReference to={published} level="rich" facts={quoted} interactive={false} />
			<ItemReference to={published} level="preview" facts={quoted} interactive={false} />
			<ItemReference to={published} level="evidence" facts={quoted} interactive={false} />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(await canvas.findAllByText("21:40", { selector: "mark" })).toHaveLength(1);
		const headings = canvas.getAllByRole("heading", { level: 2, name: reference.title });
		await expect(headings).toHaveLength(2);
		for (const heading of headings) {
			await expect(heading).toBeVisible();
		}
		await expectNoPageOverflow();
	},
});
export const DocumentPassage = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <NativeEvidence to={{ ...reference, title: longTitle }} facts={evidence} />,
	play: async ({ canvas }) => {
		canvas.getByText("Active");
		canvas.getByText(evidence.evidence.location);
		canvas.getByText(evidence.evidence.text);
		await expect(canvas.queryByText(evidence.evidence.text, { selector: "mark" })).toBeNull();
		canvas.getByText("Mira Vale");
		await expect(canvas.queryByText("Published")).toBeNull();
		await expectNoPageOverflow();
	},
});

const excerptText =
	"At high tide, take the upper ramp.\nBe at the gate by 21:40. The boat leaves at 21:45.";
export const QuotedPassage = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	render: () => (
		<DocumentExcerpt
			to={reference}
			headings={["East Quay", "Last boarding"]}
			text={excerptText}
			quote="Be at the gate by 21:40."
		/>
	),
	play: async ({ canvas }) => {
		canvas.getByText("East Quay / Last boarding");
		canvas.getByText("Be at the gate by 21:40.", { selector: "mark" });
		await expect(canvas.getByText(/At high tide/u)).toHaveTextContent(excerptText, {
			normalizeWhitespace: false,
		});
		await expectNoPageOverflow();
	},
});

export const UnmatchedQuotes = meta.story({
	render: () => (
		<div className="grid gap-3">
			<DocumentExcerpt to={reference} headings={[]} text="Gate A or Gate B" quote="Gate" />
			<DocumentExcerpt to={reference} headings={[]} text="Gate A" quote="gate A" />
			<DocumentExcerpt to={reference} headings={[]} text="Bay 111" quote="11" />
			<DocumentExcerpt to={reference} headings={[]} text="Stand on deck" quote=" " />
		</div>
	),
	play: async ({ canvas }) => {
		canvas.getByText("Gate A or Gate B");
		canvas.getByText("Gate A");
		canvas.getByText("Bay 111");
		canvas.getByText("Stand on deck");
		await expect(canvas.queryAllByText(/.*/u, { selector: "mark" })).toHaveLength(0);
	},
});

export const LiteralText = meta.story({
	globals: { theme: "dark" },
	render: () => (
		<NativeEvidence
			to={reference}
			facts={{ evidence: { kind: "comment", text: "<strong>Last boarding</strong>" } }}
		/>
	),
	play: async ({ canvas }) => {
		canvas.getByText("<strong>Last boarding</strong>");
		await expect(canvas.queryByText("Last boarding")).toBeNull();
	},
});

export const Removed = meta.story({
	render: () => <NativeEvidence to={{ ...reference, availability: "REMOVED" }} facts={evidence} />,
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("The last ferry")).toBeNull();
		await expect(canvas.queryByText(/21:40/u)).toBeNull();
	},
});

export const UnrecognizedState = meta.story({
	render: () => (
		<NativePreview
			to={{
				...reference,
				path: "Restricted / Field notes",
				state: { code: "ANOTHER_STATE", name: "New state" },
				place: { availability: "UNAVAILABLE" },
			}}
			facts={{
				people: [
					{ role: { code: "CREATOR", name: "Creator" }, person: { availability: "UNAVAILABLE" } },
				],
			}}
		/>
	),
	play: async ({ canvas }) => {
		canvas.getByText("New state");
		await expect(canvas.queryByText(/Restricted/u)).toBeNull();
		await expect(canvas.queryByText("Active")).toBeNull();
		await expect(canvas.queryByText(/Creator/u)).toBeNull();
	},
});

export const ResolvedThreads = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => (
		<Surface register="compact">
			<Comments threads={[question, finalThread]} filter="Resolved" />
		</Surface>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText(/Is that the last time/u)).toHaveLength(1);
		canvas.getByText(/Resolved by/u);
		canvas.getByText("Does the same rule apply on Sundays?");
		canvas.getByText(/18 mins ago/u);
		await expect(canvas.queryByText(/15 mins ago/u)).toBeNull();
		await expectNoPageOverflow();
	},
});

export const NoComments = meta.story({
	render: () => (
		<Surface register="native">
			<Comments threads={[finalThread]} filter="Order in doc" />
		</Surface>
	),
	play: async ({ canvas }) => {
		canvas.getByText("No comments yet");
		await expect(canvas.queryByText(/Is that the last time/u)).toBeNull();
	},
});

export const NoResolvedComments = meta.story({
	render: () => (
		<Surface register="native">
			<Comments threads={[question]} filter="Resolved" />
		</Surface>
	),
});

export const NoHistory = meta.story({
	render: () => (
		<Surface register="native">
			<RevisionHistory entries={[]} />
		</Surface>
	),
});

export const SharedRevision = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	render: () => (
		<Surface register="native">
			<RevisionHistory entries={revisions} />
		</Surface>
	),
	play: async ({ canvas }) => {
		canvas.getByText("Rue Bell and Mira Vale edited");
		canvas.getByText("Current version · Sol Marin");
		await expectNoPageOverflow();
	},
});

export const CollectionIcons = meta.story({
	render: () => (
		<Surface register="compact">
			<div className="flex items-center gap-2">
				<OutlineCollectionIcon icon="beaker" color="#0366d6" />
				<OutlineCollectionIcon icon="📚" />
				<OutlineCollectionIcon icon="letter" name="Équipe" />
				<OutlineCollectionIcon icon="letter" name="👨🏽‍🚀 Crew" />
				<OutlineCollectionIcon icon="0d1a2f3c-4b5e-4a6d-8f90-1a2b3c4d5e6f" />
				<OutlineCollectionIcon icon="unknown-symbol" color="bad-color" />
				<OutlineCollectionIcon icon={null} />
			</div>
		</Surface>
	),
	play: async ({ canvas }) => {
		canvas.getByText("📚");
		canvas.getByText("É");
		canvas.getByText("👨🏽‍🚀");
		await expect(canvas.queryByText(/0d1a2f3c|unknown-symbol/u)).toBeNull();
	},
});

export const WithheldPath = meta.story({
	render: () => (
		<NativePreview
			to={{
				...reference,
				title: undefined,
				path: "Old private folder",
				place: { availability: "UNAVAILABLE" },
			}}
		/>
	),
	play: async ({ canvas }) => {
		canvas.getByText("Active");
		await expect(canvas.queryByText(/Old private folder/u)).toBeNull();
	},
});
