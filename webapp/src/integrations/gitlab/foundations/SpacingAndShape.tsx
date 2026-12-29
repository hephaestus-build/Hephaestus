import { cn } from "cn";
import { useState } from "react";
import { Button } from "@/integrations/gitlab/components/Button";
import { Label as IssueLabel } from "@/integrations/gitlab/components/Label";
import { Link } from "@/integrations/gitlab/components/Link";
import { Progress } from "@/integrations/gitlab/components/Progress";
import { sources } from "@/integrations/gitlab/foundations/Lifecycle/catalog";
import * as x from "@/integrations/gitlab/foundations/Lifecycle/examples";
import { FoundationPair as Pair } from "./FoundationPair";
import css from "./Colors.module.css";
import docs from "@/integrations/gitlab/foundations/Lifecycle/guide.module.css";

const spacing = [2, 4, 8, 12, 16, 24, 32, 40, 48];
const radii = [
	["radius-sm", "Small · 2"],
	["radius", "Base · 4"],
	["radius-lg", "Large · 8"],
	["pill", "Pill · 16"],
] as const;

export function SpacingAndShape() {
	const [viewed, setViewed] = useState(1);
	return (
		<div className={docs.page}>
			<section className={docs.block}>
				<h2>Spacing</h2>
				<p>
					The spacing scale starts from an 8 px grid. A label uses 2 px above and below the text and
					6 px on each side. A row pairs a 24 px avatar with an 8 px gap.
				</p>
				<Pair>
					<div>
						{spacing.map((length, index) => (
							<div className={docs.space} key={length}>
								<code>{index + 1}</code>
								<span>{length} px</span>
								<span
									className={docs.measure}
									style={{ "--length": `var(--gl-space-${index + 1})` }}
								/>
							</div>
						))}
					</div>
				</Pair>
			</section>
			<section className={docs.block}>
				<h2>Borders and radius</h2>
				<p>
					Panels use a 1 px border. A scoped label uses its project color for a 2 px border. The
					corner sizes below are in pixels.
				</p>
				<Pair>
					<div>
						<div className={docs.corners}>
							{radii.map(([key, label]) => (
								<span key={label} style={{ "--radius": `var(--gl-${key})` }}>
									{label}
								</span>
							))}
						</div>
						<div className={css.row}>
							<IssueLabel label={x.priority} register="native" />
							<IssueLabel label={x.priority} register="compact" />
						</div>
					</div>
				</Pair>
			</section>
			<section className={docs.block}>
				<h2>Elevation</h2>
				<p>
					Keep list rows flat. A card on an issue board casts a shadow 1 px below the card with a 2
					px blur. The shadow uses 16% opacity on light surfaces and 40% on dark surfaces.
				</p>
				<Pair>
					<div>
						<div className={cn(css.panel, css.inset)}>Panel · No shadow</div>
						<div className={cn(css.panel, css.inset, docs.raised)}>Issue card · 0 1px 2px</div>
					</div>
				</Pair>
			</section>
			<section className={docs.block}>
				<h2>Motion</h2>
				<p>
					A preview is read-only. Open the source to act on a merge request. The buttons below
					change this guide only. Try the Tab key to see the focus ring. Controls change color in
					200 ms. The spinner turns once per second. Reduced motion stops both effects.
				</p>
				<Pair>
					<div>
						<div className={css.row}>
							<Button variant="confirm" onClick={() => setViewed(viewed === 2 ? 0 : viewed + 1)}>
								{viewed === 2 ? "Reset example" : "View next file"}
							</Button>
							<Button disabled>Unavailable</Button>
							<Button disabled loading>
								Loading
							</Button>
						</div>
						<Progress label="Files viewed" count={viewed} total={2} tone="info" />
						<code className={css.code}>200ms cubic-bezier(0.22, 0.61, 0.36, 1)</code>
					</div>
				</Pair>
			</section>
			<section className={docs.block}>
				<h2>Sources</h2>
				<div className={docs.links}>
					<Link href={sources.avatar}>Avatars</Link>
					<Link href={sources.button}>Buttons</Link>
				</div>
			</section>
		</div>
	);
}
