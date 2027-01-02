import { cn } from "cn";
import { Link } from "@/integrations/github/components/Link";
import { State } from "@/integrations/github/components/State";
import { pulls } from "@/integrations/github/components/states";
import { sources } from "./sources";
import g from "./Guide.module.css";
import s from "./Primer.module.css";

const themes = [
	["Light", s.lightSample],
	["Dark", s.darkSample],
	["Dark dimmed", s.dimmed],
] as const;
const roles = [
	["Canvas", "canvas"],
	["Inset", "subtle"],
	["Overlay", "overlay"],
	["Text", "text"],
	["Secondary text", "muted"],
	["Border", "border"],
	["Link", "link"],
	["Open", "open"],
	["Attention", "attention"],
	["Closed pull request", "danger"],
	["Merged", "done"],
	["Selected tab", "current"],
	["Focus ring", "focus"],
	["Added line", "success-muted"],
	["Removed line", "danger-muted"],
	["Selected line", "highlight"],
] as const;
export function Colors() {
	return (
		<div className={cn(s.base, g.guide)}>
			<p>Use Primer color roles for surfaces, text, focus and changes to code.</p>
			<section className={s.stack}>
				<h2>Color roles</h2>
				<div className={g.cards}>
					{themes.map(([name, theme]) => (
						<div className={cn(s.base, theme, g.card, s.stack)} key={name}>
							<h3>{name}</h3>
							{roles.map(([role, token]) => (
								<div key={role} className={s.group}>
									<span
										aria-hidden
										className={g.color}
										style={{ "--sample": `var(--gh-${token})` }}
									/>
									{role}
									<code className={cn(s.end, s.muted)}>--gh-{token}</code>
								</div>
							))}
							<div className={cn(s.group, g.rule)}>
								<State state={pulls.OPEN} size="small" />
								<State state={pulls.MERGED} size="small" />
								<State state={pulls.CLOSED} size="small" />
							</div>
						</div>
					))}
				</div>
				<p>
					In dimmed mode, brighter secondary text, links, red and purple improve contrast on inset
					panels. Filled states use white text. Dark primary buttons keep a darker green when
					hovered or pressed.
				</p>
			</section>
			<div className={s.group}>
				<Link text="Primer primitives 11.10.1" href={sources.primer} />
			</div>
		</div>
	);
}
