import { cn } from "cn";
import { useState, type ReactNode } from "react";
import { InlineLink } from "@/components/ui/inline-link";
import { Input } from "@/components/ui/input";
import { Mark } from "@/integrations/figma/components/Mark";
import { Stamp, type StampKind } from "@/integrations/figma/components/Stamp";
import {
	fileStates,
	branchStates,
	commentStates,
	devStates,
	changed,
	voteStates,
} from "@/integrations/figma/components/states";
import { SymbolIcon, type SymbolName } from "./glyphs";
import { source } from "./sources";
import g from "./Icons.module.css";
import s from "./tokens.module.css";

const meaning = {
	design: "Figma Design file",
	jam: "FigJam board",
	folder: "Folder in the file browser",
	frame: "Frame on a page",
	section: "Named area of a canvas",
	page: "Page in a design file",
	branch: "Branch of a main file",
	merge: "Merge into the main file",
	instance: "Component instance",
	set: "Component set",
	component: "Main component",
	variant: "Variant in a set",
	text: "Text layer",
	box: "Rectangle or empty checkbox",
	layout: "Auto layout frame",
	variable: "Variable or alias",
	eye: "Visible layer",
	hidden: "Hidden layer",
	lock: "Locked layer or limited access",
	sticky: "Sticky note",
	shape: "Shape with text",
	table: "Table of related values",
	connector: "Link two board objects",
	vector: "Vector pen",
	pointer: "Move tool",
	comment: "Comment thread",
	reply: "Reply in thread",
	stamp: "Stamp a reaction",
	clock: "Time or pending review",
	version: "Version history",
	check: "Approved or completed",
	resolved: "Resolved comment",
	code: "Dev Mode",
	alert: "Conflict or missing value",
	dash: "No status",
	archive: "Archived branch",
	trash: "Deleted file",
	play: "Present prototype",
	team: "People with access",
	plus: "Add or zoom in",
	send: "Post a comment",
	close: "Close panel",
	more: "More options",
	down: "Open menu or expanded layer",
	spotlight: "Spotlight the presenter",
	link: "Copy link",
	publish: "Publish a library update",
	unknown: "Unknown status or help",
	star: "Star a file",
	search: "Find files or layers",
	right: "Collapsed layer",
	list: "List formatting",
	bold: "Bold text",
	strike: "Strikethrough",
	agent: "Ask agent",
	hand: "Pan the board",
	author: "Show sticky author",
	horizontal: "Horizontal flow",
	vertical: "Vertical flow",
	wrap: "Wrap items",
	gap: "Gap between items",
	insetX: "Horizontal padding",
	insetY: "Vertical padding",
	align: "Alignment settings",
	corners: "Resize or adjust individual corners",
	grid: "Grid flow",
	color: "Color variable",
	boolean: "Boolean variable",
	library: "Library",
	duplicate: "Duplicate to drafts",
	cell: "Table cell",
	codeblock: "Code block",
	sidebar: "Toggle sidebar",
	minus: "Zoom out",
	collapse: "Collapse all layers",
	settings: "Layer options",
} satisfies Record<SymbolName, string>;

const symbols = Object.keys(meaning).filter((key): key is SymbolName =>
	Object.hasOwn(meaning, key),
);
const stamps = ["star", "up", "down", "question", "heart", "plus", "flame"] satisfies StampKind[];
const states = [
	...Object.values(fileStates),
	...Object.values(branchStates),
	...Object.values(commentStates),
	...Object.values(devStates),
	changed,
	...Object.values(voteStates),
];

function Pair({ children }: { children: ReactNode }) {
	return (
		<span className={g.pair}>
			{["light", "dark"].map((theme) => (
				<span key={theme} className={theme}>
					<span className={s.root}>{children}</span>
				</span>
			))}
		</span>
	);
}
function sizeFor(name: SymbolName) {
	if (name === "design" || name === "jam") {
		return 20;
	}
	return name === "code" ? 14 : 16;
}
function ink(name: SymbolName) {
	if (["component", "instance", "set", "variant"].includes(name)) {
		return s.purple;
	}
	if (name === "code" || name === "check") {
		return s.green;
	}
	return name === "alert" ? s.amber : undefined;
}

export function Icons() {
	const [query, setQuery] = useState("");
	const match = (name: string) => name.toLowerCase().includes(query.trim().toLowerCase());
	const items = [
		{
			key: "brand",
			name: "Figma",
			description: "Official full-color mark",
			example: <Mark size={24} aria-hidden />,
		},
		...symbols.map((name) => ({
			key: name,
			name,
			description: `${meaning[name]} · ${sizeFor(name)} px`,
			example: <SymbolIcon name={name} className={ink(name)} size={sizeFor(name)} />,
		})),
		...stamps.map((name) => ({
			key: `stamp-${name}`,
			name: `Stamp · ${name}`,
			description: "Lasting FigJam reaction",
			example: <Stamp kind={name} size={24} />,
		})),
		...states.map(({ label, ink: color, icon: Icon }, index) => ({
			key: `state-${index}`,
			name: label,
			description: "State and foreground",
			example: <Icon className={color} size={20} aria-hidden />,
		})),
	].filter((item) => match(`${item.name} ${item.description}`));
	return (
		<div className={cn(s.root, g.catalogue)}>
			<h2>Icons</h2>
			<p>
				The main component has four solid diamonds. An instance has one hollow diamond. A state
				label explains the meaning of its color.
			</p>
			<p>
				Each symbol appears on light and dark surfaces. The final group pairs each state with its
				foreground.
			</p>
			<div className={s.inline}>
				<InlineLink href={source.ui3} external>
					UI3
				</InlineLink>
				<InlineLink href={source.brand} external>
					Brand assets
				</InlineLink>
				<InlineLink href={source.stamp} external>
					Stamps
				</InlineLink>
			</div>
			<Input
				type="search"
				aria-label="Find an icon"
				placeholder="Find an icon"
				value={query}
				onValueChange={setQuery}
			/>
			{items.length === 0 ? (
				<p role="status">No icons match this search.</p>
			) : (
				<ul className={g.grid}>
					{items.map(({ name, key, description, example }) => (
						<li key={key}>
							<Pair>{example}</Pair>
							<span>
								<strong>{name}</strong>
								<span className={s.muted}>{description}</span>
							</span>
						</li>
					))}
				</ul>
			)}
		</div>
	);
}
