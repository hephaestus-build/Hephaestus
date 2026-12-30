import { cn } from "cn";
import { Timestamp } from "@/integrations/figma/components/Timestamp";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import s from "@/integrations/figma/foundations/tokens.module.css";

export function CaptureNote({ at, omissions }: { at?: Date; omissions: string }) {
	return (
		<div className={cn(s.root, s.stack, s.muted)}>
			{at && (
				<span className={s.inline}>
					<SymbolIcon name="clock" size={14} />
					Captured <Timestamp at={at} />
				</span>
			)}
			<span>{omissions}</span>
		</div>
	);
}
