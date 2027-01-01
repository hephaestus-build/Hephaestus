import { cn } from "cn";
import { FigmaPath, type Surface } from "./Design";
import { FolderRow } from "./FolderRow";
import { TrailTile } from "./trail";
import { JamTile } from "./workshop";
import f from "./FileBrowser.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export function FileBrowser({ register = "native" }: Surface) {
	return (
		<div className={cn(s.root, s.panel, f.browser)}>
			<FigmaPath
				register={register}
				parts={[
					{ icon: "team", name: "Trail team" },
					{ icon: "folder", name: "Field guides" },
					{ icon: "folder", name: "Navigation" },
				]}
			/>
			<div className={f.grid}>
				<FolderRow
					folder={{
						name: "Map symbols",
						parent: "Navigation",
						access: "inherited",
						count: 4,
						color: "green",
					}}
				/>
				<FolderRow folder={{ name: "Research", access: "limited", count: 2, color: "violet" }} />
			</div>
			<strong>Files</strong>
			<div className={f.grid}>
				<TrailTile register={register} />
				<JamTile register={register} />
			</div>
		</div>
	);
}
