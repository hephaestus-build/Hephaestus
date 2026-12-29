import { cn } from "cn";
import { AlignmentGrid, type Alignment } from "@/integrations/figma/components/AlignmentGrid";
import { Direction, type Flow } from "@/integrations/figma/components/Direction";
import { ValueField } from "@/integrations/figma/components/ValueField";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import type { Surface } from "./Design";
import { Properties } from "./DesignCanvas";
import a from "./AutoLayout.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export interface Layout {
	width: "Hug" | "Fill" | number;
	height: "Hug" | "Fill" | number;
	flow: Flow;
	position: Alignment;
	gap: number | "Auto";
	horizontal: number;
	vertical: number;
	clip: boolean;
}

export function AutoLayout({ layout, register = "native" }: Surface & { layout: Layout }) {
	if (register === "compact") {
		return (
			<Properties
				title="Auto layout"
				register={register}
				items={[
					{ name: "Flow", value: layout.flow },
					{ name: "Alignment", value: layout.position },
					{ name: "Size", value: `${layout.width} × ${layout.height}` },
					{ name: "Gap", value: String(layout.gap) },
					{ name: "Padding", value: `${layout.horizontal} × ${layout.vertical}` },
					{ name: "Clip content", value: layout.clip ? "On" : "Off" },
				]}
			/>
		);
	}
	return (
		<div className={cn(s.root, a.panel)}>
			<div className={a.heading}>
				<strong>Auto layout</strong>
				<SymbolIcon name="corners" />
				<span>
					<SymbolIcon name="layout" />
				</span>
			</div>
			<div className={a.grid}>
				<ValueField label="Width" value={String(layout.width)} prefix="W" menu />
				<ValueField label="Height" value={String(layout.height)} prefix="H" menu />
				<Direction flow={layout.flow} />
				<AlignmentGrid position={layout.position} />
				<ValueField label="Gap" value={String(layout.gap)} icon="gap" menu />
				<ValueField label="Horizontal padding" value={String(layout.horizontal)} icon="insetX" />
				<ValueField label="Vertical padding" value={String(layout.vertical)} icon="insetY" />
				<div className={a.clip}>
					<SymbolIcon name={layout.clip ? "check" : "box"} />
					Clip content<span className="sr-only">{layout.clip ? " On" : " Off"}</span>
					<SymbolIcon name="down" className={s.trailing} />
				</div>
				<span className={a.align}>
					<SymbolIcon name="align" />
				</span>
				<span className={a.corners}>
					<SymbolIcon name="corners" />
				</span>
			</div>
		</div>
	);
}
