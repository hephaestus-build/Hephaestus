import { cn } from "cn";
import { Link } from "@/integrations/github/components/Link";
import { Skeleton } from "@/integrations/github/components/Skeleton";
import { Spinner } from "@/integrations/github/components/Spinner";
import { sources } from "./sources";
import { ButtonExamples } from "./Specimens";
import g from "./Guide.module.css";
import s from "./Primer.module.css";

const radii = [
	["radius-sm", "3 px", "Progress bar"],
	["radius", "6 px", "Comment"],
	["radius-lg", "12 px", "Large corner"],
	["pill", "Full", "State label"],
] as const;
export function SpacingAndShape() {
	return (
		<div className={cn(s.base, g.guide)}>
			<p>
				Use Primer spacing, corners and elevation to show which controls and comments belong
				together.
			</p>
			<section className={s.stack}>
				<h2>Spacing</h2>
				<p>
					Leave 4 px between an icon and its label, 8 px between related controls and 16 px around
					comment text.
				</p>
				<div className={g.cards}>
					{[2, 4, 8, 12, 16, 24, 32, 40, 48].map((n) => (
						<div className={g.step} key={n}>
							<code>--gh-{n}</code>
							<span>{n} px</span>
							<span aria-hidden className={g.scale} style={{ "--measure": `var(--gh-${n})` }} />
						</div>
					))}
				</div>
			</section>
			<section className={s.stack}>
				<h2>Borders and radius</h2>
				<div className={g.group}>
					{radii.map(([token, value, use]) => (
						<div key={token} className={s.stack}>
							<div className={g.corner} style={{ "--corner": `var(--gh-${token})` }}>
								{use}
							</div>
							<code>
								{value} · --gh-{token}
							</code>
						</div>
					))}
				</div>
				<div className={s.group}>
					<span className={g.corner}>1 px border</span>
					<span className={cn(g.corner, g.ring)}>2 px focus outline</span>
				</div>
			</section>
			<section className={s.stack}>
				<h2>Elevation</h2>
				<div className={g.cards}>
					<div className={cn(g.card, s.stack)}>
						<b>Comment</b>
						<span>Border only</span>
						<code>--gh-border</code>
					</div>
					<div className={cn(g.card, s.stack, g.raised)}>
						<b>Raised control</b>
						<span>1 px offset · 1 and 2 px blur</span>
						<code>--gh-raised</code>
					</div>
					<div className={cn(g.card, s.stack, g.overlay)}>
						<b>Hovercard</b>
						<span>6 px offset · 12 and 18 px blur</span>
						<code>--gh-shadow</code>
					</div>
				</div>
			</section>
			<section className={s.stack}>
				<h2>Motion</h2>
				<div className={cn(s.stack, g.card)}>
					<ButtonExamples />
					<div className={g.cards}>
						<div className={s.group}>
							<Spinner label="Loading the conversation" />
							<span aria-hidden>Loading the conversation</span>
						</div>
						<Skeleton avatar label="Loading the author" />
					</div>
				</div>
				<p>
					The button changes this example only. The spinner turns once per second. Reduced motion
					stops rotation, the skeleton pulse and button transitions. The pulse and 80 ms transition
					are estimates.
				</p>
			</section>
			<p>
				Primer supplies the roles and component measurements. The issue type corners, narrow layouts
				and spacing between components are visual estimates.
			</p>
			<div className={s.group}>
				<Link
					text="Primer React 38.50.0"
					href="https://github.com/primer/react/tree/4dca8fd23d53c4b5686ac9302d999750942f2590/packages/react/src"
				/>
				<Link text="Progress bar" href={sources.progress} />
				<Link text="Spinner" href={sources.spinner} />
			</div>
		</div>
	);
}
