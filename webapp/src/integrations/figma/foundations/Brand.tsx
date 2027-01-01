import { cn } from "cn";
import { InlineLink } from "@/components/ui/inline-link";
import { Mark } from "@/integrations/figma/components/Mark";
import type { Surface } from "@/integrations/figma/examples/Design";
import { Examples } from "./Examples";
import { Wordmark } from "./gallery";
import { source } from "./sources";
import g from "./Foundations.module.css";
import s from "./tokens.module.css";

const documentation = [
	["Plugin color roles", source.theme],
	["UI3 controls", source.ui3],
	["Sticky notes", source.sticky],
	["FigJam fills", source.colors],
	["Components and instances", source.fundamentals],
	["Dev Mode statuses", source.dev],
	["Folder access", source.folders],
	["Voting", source.vote],
	["File browser", source.files],
	["Connectors", source.connector],
	["Auto layout", source.flows],
	["Branch review", source.review],
	["Version history", source.version],
	["Restore a file", source.trash],
	["Figma brand assets", source.brand],
] as const;
export function Brand({ register = "native" }: Surface) {
	return (
		<article className={cn(s.scheme, g.guide)}>
			<section>
				<h2>Wordmark and icon</h2>
				<p>
					Use the black or white wordmark to identify the source. When space is tight, use the
					full-color icon on white or black.
				</p>
				<Examples>
					<div className={g.identity}>
						<Wordmark register={register} />
					</div>
					<div className={g.identity}>
						<Mark size={register === "native" ? 32 : 16} />
					</div>
				</Examples>
				<h3>Clear space</h3>
				<p>
					Leave one mark height clear on every side. Align the mark with an outer edge and keep the
					margins even.
				</p>
				<p>
					Keep the original colors and proportions. Show the Hephaestus identity more prominently
					than the source mark.
				</p>
				<div className={g.wrap}>
					<InlineLink href={source.brandBook} external tone="prose">
						Figma Brand Book
					</InlineLink>
				</div>
			</section>
			<section>
				<h2>Sources</h2>
				<p>
					The mark and wordmarks come from Figma Brand Assets. The interface symbols are original
					drawings. The trail, people, notes and votes are examples.
				</p>
				<div className={g.links}>
					{documentation.map(([label, href]) => (
						<InlineLink key={href} href={href} external tone="prose">
							{label}
						</InlineLink>
					))}
				</div>
			</section>
		</article>
	);
}
