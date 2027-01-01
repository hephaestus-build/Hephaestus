import { cn } from "cn";
import type { ReactNode } from "react";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import p from "@/integrations/figma/examples/Workshop.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

const groups = [
	["pointer", "hand"],
	["pen", "sticky", "shape", "connector"],
	["text", "section", "table", "stamp", "comment"],
	["agent", "plus"],
] as const;
type Tool = (typeof groups)[number][number];

/** Read-only snapshot of the tool in use. */
export function BoardTools({ active, vote }: { active: Tool; vote?: ReactNode }) {
	const toolbar = (
		<div
			className={cn(s.root, p.tools)}
			dir="ltr"
			role="group"
			aria-label={`FigJam tools, ${active} selected`}
		>
			{groups.map((group) => (
				<div key={group[0]} className={p.toolGroup}>
					{group.map((name) => (
						<span key={name} data-tool={name} data-active={active === name}>
							{name === "pen" && <b className={p.pen} />}
							{name === "sticky" && <b className={p.stack} />}
							{name === "shape" && (
								<svg aria-hidden className={p.shapes} viewBox="0 0 30 30" width="28" height="28">
									<rect x="1" y="1" width="18" height="18" rx="3" />
									<circle cx="20" cy="20" r="9" />
								</svg>
							)}
							{name !== "pen" && name !== "sticky" && name !== "shape" && (
								<SymbolIcon name={name} size={20} />
							)}
						</span>
					))}
				</div>
			))}
		</div>
	);
	if (vote === undefined) {
		return toolbar;
	}
	return (
		<div className={cn(s.root, p.dock)} dir="ltr">
			<div className={p.vote}>{vote}</div>
			{toolbar}
		</div>
	);
}
export function ZoomControls() {
	return (
		<div className={cn(s.root, p.controls)} role="img" aria-label="Zoom and help">
			<div className={p.zoom}>
				<SymbolIcon name="minus" />
				<SymbolIcon name="plus" />
			</div>
			<span className={p.help}>?</span>
		</div>
	);
}
