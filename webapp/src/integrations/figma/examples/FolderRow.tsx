import { cn } from "cn";
import { Counter } from "@/integrations/figma/components/Counter";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import f from "./FolderRow.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export interface Folder {
	name: string;
	access: "inherited" | "limited";
	parent?: string;
	count?: number;
	color?: "blue" | "green" | "violet";
}
export function FolderRow({ folder }: { folder: Folder }) {
	return (
		<div className={cn(s.root, f.row)} data-color={folder.color}>
			<SymbolIcon name="folder" className={f.icon} size={24} />
			<div className={s.stack}>
				<strong>{folder.name}</strong>
				{folder.access === "limited" ? (
					<span className={s.inline}>
						<SymbolIcon name="lock" size={14} />
						<span>
							Only people added to <bdi>{folder.name}</bdi> can access
						</span>
					</span>
				) : (
					folder.parent !== undefined && (
						<span className={s.subtitle}>
							Anyone in <bdi>{folder.parent}</bdi> can access
						</span>
					)
				)}
			</div>
			{folder.count !== undefined && <Counter value={folder.count} />}
		</div>
	);
}
