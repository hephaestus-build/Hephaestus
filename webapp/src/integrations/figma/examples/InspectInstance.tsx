import { cn } from "cn";
import { ColorChip } from "@/integrations/figma/components/ColorChip";
import { ValueField } from "@/integrations/figma/components/ValueField";
import { AutoLayout } from "./AutoLayout";
import { LayerRow, type Surface } from "./Design";
import { FrameDetail } from "./trail";
import f from "./FileBrowser.module.css";
import s from "@/integrations/figma/foundations/tokens.module.css";

export function InspectInstance({ register = "native" }: Surface) {
	return (
		<div className={cn(s.root, f.grid)}>
			<FrameDetail register={register} />
			<div className={s.center}>
				<LayerRow layer={{ kind: "instance", name: "Save map" }} register={register} />
				<div className={s.split}>
					<ValueField label="State" prefix="State" value="Default" menu />
					<ColorChip color="forest" />
				</div>
				<AutoLayout
					register={register}
					layout={{
						position: "center",
						width: 216,
						height: 40,
						flow: "horizontal",
						horizontal: 10,
						vertical: 8,
						gap: 5,
						clip: false,
					}}
				/>
			</div>
		</div>
	);
}
