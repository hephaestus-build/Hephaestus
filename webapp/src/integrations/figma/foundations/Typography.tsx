import { cn } from "cn";
import { Timestamp } from "@/integrations/figma/components/Timestamp";
import { Examples } from "./Examples";
import { capturedAt } from "./fixtures";
import { SymbolIcon } from "./glyphs";
import g from "./Foundations.module.css";
import s from "./tokens.module.css";

const type = [
	["caption", "11 / 16", 400, "Edited yesterday"],
	["body", "12 / 17", 400, "Trail maps"],
	["label", "13 / 20", 500, "Save the map offline"],
	["heading", "14 / 20", 600, "Before leaving home"],
	["large", "16 / 24", 400, "No signal after the first bend"],
] as const;
export function Typography() {
	return (
		<article className={cn(s.scheme, g.guide)}>
			<section>
				<h2>Type</h2>
				<p>
					Inter is first in the font stack. The system font takes its place when Inter is
					unavailable. These sizes assume a 16 px root.
				</p>
				<Examples>
					<div className={g.type}>
						{type.map(([key, size, weight, text]) => (
							<div key={key}>
								<code>
									{size} px · {weight}
								</code>
								<span style={{ "--weight": weight, "--size": `var(--${key})` }}>{text}</span>
							</div>
						))}
					</div>
				</Examples>
			</section>
			<section>
				<h2>Words and time</h2>
				<p>
					Use Folder, Drafts and Trash for file locations. A branch can be In review, Changes
					suggested or Approved.
				</p>
				<div className={cn(s.root, g.wrap)}>
					<span>Edited yesterday</span>
					<span>
						Captured <Timestamp at={capturedAt} />
					</span>
					<span className={s.inline}>
						<SymbolIcon name="clock" />
						05:00
					</span>
				</div>
				<p>
					The edit time belongs to the file. The capture time tells you when Hephaestus copied the
					excerpt. The FigJam timer shows minutes and seconds.
				</p>
				<h3>Evidence</h3>
				<p>
					The current capture provides words, labels and parent relationships. The illustrated
					examples add paper colors, authors and stamps. Only show those details when the source
					provides them.
				</p>
				<p>
					Count votes per object. During voting, show only the participant’s own votes and hide
					other cursors.
				</p>
			</section>
		</article>
	);
}
